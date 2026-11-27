package com.assiance.memo

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.util.AttributeSet
import android.util.Log
import android.util.LruCache
import android.view.View
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 录音波形视图。
 *
 * 数据来源是**解码后的真实音频包络**，不再用 Visualizer 实时数据（那条链路在
 * Compose 版里从未接通，且只在播放时才有值，暂停后就没了）。解码由
 * [AudioWaveformLoader] 在后台线程完成，视图只负责绘制。
 *
 * 绘制上分了两种颜色：进度左侧为「已播放」，右侧为「未播放」。进度由调用方通过
 * [setProgress] 推进（播放中的条目 100ms 推一次），因此播放、暂停、拖动进度条时
 * 波形都能跟着变。
 *
 * 没有波形数据时（文件不存在 / 解码失败）画一条低矮的占位波形，而不是规则锯齿 ——
 * 占位图的职责只是撑住布局高度，不该让用户误以为那是录音内容。
 */
class AudioWaveView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val barRect = RectF()

    /** 归一化到 0..1 的包络，长度固定为 [AudioWaveformLoader.TARGET_BUCKETS]。 */
    private var waveform: FloatArray = FloatArray(0)

    private var progress = 0f
    private var loadedPath: String? = null

    /** 每次切换文件自增；后台解码回来时用它丢弃过期结果。 */
    private var loadToken = 0

    private var playedColor = Color.parseColor("#4CAF50")
    private var unplayedColor = Color.parseColor("#554CAF50")

    /** 一根柱至少占 3dp，宽度不够时按比例减少柱数，而不是画到视图外面。 */
    private val minSlotPx = 3f * resources.displayMetrics.density

    /**
     * 由调用方按主题设置两段颜色。
     *
     * @param played 进度左侧（已播放）颜色，通常传主题主色
     * @param unplayed 进度右侧（未播放）颜色，通常传 onSurfaceVariant 加透明度
     */
    fun setColors(played: Int, unplayed: Int) {
        if (playedColor == played && unplayedColor == unplayed) return
        playedColor = played
        unplayedColor = unplayed
        invalidate()
    }

    /**
     * 切换到指定音频文件并异步加载波形。传 null 清空。
     *
     * 同一个路径重复调用直接忽略；切换到新路径时，旧文件的解码结果即使晚到也会被丢弃，
     * 不会出现「A 文件的波形闪现在 B 条目上」。
     */
    fun setAudioFilePath(path: String?) {
        if (path == loadedPath) return
        loadedPath = path
        val token = ++loadToken
        waveform = FloatArray(0)
        invalidate()
        if (path == null) return

        Thread({
            val data = AudioWaveformLoader.load(path)
            post {
                if (token == loadToken) {
                    waveform = data ?: FloatArray(0)
                    invalidate()
                }
            }
        }, "memo-waveform").start()
    }

    /** 设置播放进度（0..1）。变化过小时不重绘，100ms 一次的推进不会白刷。 */
    fun setProgress(fraction: Float) {
        val value = fraction.coerceIn(0f, 1f)
        if (abs(value - progress) < 0.002f) return
        progress = value
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        val left = paddingLeft.toFloat()
        val right = (width - paddingRight).toFloat()
        val usable = right - left
        if (usable <= 0f || height <= 0) return

        val centerY = height / 2f
        val maxBarHeight = height * 0.76f
        val data = waveform
        val maxBars = max(1, (usable / minSlotPx).toInt())
        // 有真实数据时柱数不超过数据量；占位图也用同一套布局，只是振幅取固定模式。
        val barCount = if (data.isEmpty()) min(maxBars, 80) else min(data.size, maxBars)
        if (barCount <= 0) return

        val slot = usable / barCount
        val barWidth = max(1.5f, slot * 0.62f)
        val radius = barWidth / 2f
        val playedX = left + usable * progress

        for (i in 0 until barCount) {
            val amplitude = if (data.isEmpty()) {
                placeholderAmplitude(i, barCount)
            } else {
                data[(i.toLong() * data.size / barCount).toInt()]
            }
            val barHeight = maxBarHeight * amplitude.coerceIn(0.06f, 1f)
            val centerX = left + (i + 0.5f) * slot
            val x = centerX - barWidth / 2f

            barRect.set(x, centerY - barHeight / 2f, x + barWidth, centerY + barHeight / 2f)
            barPaint.color = if (centerX <= playedX) playedColor else unplayedColor
            canvas.drawRoundRect(barRect, radius, radius, barPaint)
        }
    }

    /** 占位波形：确定性的低频起伏，柔和且不像"假数据"。 */
    private fun placeholderAmplitude(index: Int, count: Int): Float {
        val t = index / count.toFloat()
        return 0.14f + 0.10f * abs(sin(t * 17f)) + 0.05f * abs(sin(t * 43f + 0.7f))
    }
}

/**
 * 从音频文件解码波形包络（纯平台 API，不新增依赖）。
 *
 * 为什么不能按文件字节直接读 PCM：录音由 MediaRecorder 以 **MPEG_4 容器 + AAC** 写出，
 * 文件扩展名虽然是 `.mp3`，内容却是压缩码流。旧实现按 16-bit PCM 逐字节读取，
 * 得到的是容器/压缩数据，画出来是随机噪声。这里统一走 MediaExtractor + MediaCodec，
 * 由系统按内容探测格式，不依赖扩展名。
 *
 * 输出 PCM 的编码以**解码器输出格式**为准：`KEY_PCM_ENCODING` 缺失时按文档默认的
 * 16-bit 处理；采样率同样取输出格式（HE-AAC 等会输出 2 倍采样率）。
 */
private object AudioWaveformLoader {

    const val TARGET_BUCKETS = 256

    /** 中间层按 50ms 一块累计 RMS；1 小时录音约 7.2 万块，内存很小。 */
    private const val BLOCK_MS = 50

    private const val MAX_IDLE_POLLS = 400

    private val cache = object : LruCache<String, FloatArray>(16) {}

    fun load(path: String): FloatArray? {
        val file = File(path)
        if (!file.isFile) return null
        val key = "${file.absolutePath}:${file.length()}:${file.lastModified()}"
        synchronized(cache) { cache.get(key) }?.let { return it }

        val result = decode(path) ?: return null
        synchronized(cache) { cache.put(key, result) }
        return result
    }

    private fun decode(path: String): FloatArray? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(path)

            var trackIndex = -1
            var inputFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME)
                if (mime != null && mime.startsWith("audio/")) {
                    trackIndex = i
                    inputFormat = format
                    break
                }
            }
            val format = inputFormat ?: return null
            extractor.selectTrack(trackIndex)

            val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            var channels = max(1, format.getInteger(MediaFormat.KEY_CHANNEL_COUNT))
            var sampleRate = max(8000, format.getInteger(MediaFormat.KEY_SAMPLE_RATE))
            var pcmEncoding = AudioFormat.ENCODING_PCM_16BIT
            var blockFrames = max(1, sampleRate * BLOCK_MS / 1000)

            val blocks = ArrayList<Float>(512)
            var blockSum = 0.0
            var blockCount = 0

            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var idlePolls = 0

            while (!outputDone) {
                if (!inputDone) {
                    val inIndex = codec.dequeueInputBuffer(10_000)
                    if (inIndex >= 0) {
                        val inBuffer = codec.getInputBuffer(inIndex)
                        val size = if (inBuffer != null) extractor.readSampleData(inBuffer, 0) else -1
                        if (size < 0) {
                            codec.queueInputBuffer(
                                inIndex, 0, 0, 0,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                            )
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIndex, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }

                val outIndex = codec.dequeueOutputBuffer(info, 10_000)
                when {
                    outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outputFormat = codec.outputFormat
                        if (outputFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            sampleRate = max(
                                8000,
                                outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE),
                            )
                        }
                        if (outputFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            channels = max(
                                1,
                                outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT),
                            )
                        }
                        if (outputFormat.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                            pcmEncoding = outputFormat.getInteger(MediaFormat.KEY_PCM_ENCODING)
                        }
                        blockFrames = max(1, sampleRate * BLOCK_MS / 1000)
                        idlePolls = 0
                    }

                    outIndex >= 0 -> {
                        if (info.size > 0 &&
                            info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0
                        ) {
                            val outBuffer = codec.getOutputBuffer(outIndex)
                            if (outBuffer != null) {
                                outBuffer.position(info.offset)
                                outBuffer.limit(info.offset + info.size)
                                readAmplitudes(outBuffer, pcmEncoding, channels) { amplitude ->
                                    blockSum += amplitude * amplitude
                                    blockCount++
                                    if (blockCount >= blockFrames) {
                                        blocks.add(sqrt(blockSum / blockCount).toFloat())
                                        blockSum = 0.0
                                        blockCount = 0
                                    }
                                }
                            }
                        }
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                            outputDone = true
                        }
                        codec.releaseOutputBuffer(outIndex, false)
                        idlePolls = 0
                    }

                    else -> {
                        // 解码器异常时会一直 TRY_AGAIN_LATER，给一个上限避免后台线程卡死。
                        if (++idlePolls > MAX_IDLE_POLLS) return null
                    }
                }
            }

            if (blockCount > 0) {
                blocks.add(sqrt(blockSum / blockCount).toFloat())
            }
            if (blocks.isEmpty()) return null

            return normalize(resample(blocks, TARGET_BUCKETS))
        } catch (e: Exception) {
            Log.w("AudioWaveView", "波形解码失败: $path", e)
            return null
        } finally {
            try {
                codec?.stop()
            } catch (_: Exception) {
                // configure/start 失败时 stop 不合法，忽略
            }
            try {
                codec?.release()
            } catch (_: Exception) {
                // ignore
            }
            try {
                extractor.release()
            } catch (_: Exception) {
                // ignore
            }
        }
    }

    /** 把解码出的 PCM 压成逐帧振幅（多声道取峰值），再交给分块累加。 */
    private inline fun readAmplitudes(
        buffer: ByteBuffer,
        encoding: Int,
        channels: Int,
        onAmplitude: (Float) -> Unit,
    ) {
        val channelCount = max(1, channels)
        when (encoding) {
            AudioFormat.ENCODING_PCM_16BIT -> {
                val samples = buffer.order(ByteOrder.nativeOrder()).asShortBuffer()
                val frames = samples.remaining() / channelCount
                var index = 0
                repeat(frames) {
                    var peak = 0f
                    repeat(channelCount) {
                        val value = abs(samples.get(index++) / 32768f)
                        if (value > peak) peak = value
                    }
                    onAmplitude(peak)
                }
            }

            AudioFormat.ENCODING_PCM_FLOAT -> {
                val samples = buffer.order(ByteOrder.nativeOrder()).asFloatBuffer()
                val frames = samples.remaining() / channelCount
                var index = 0
                repeat(frames) {
                    var peak = 0f
                    repeat(channelCount) {
                        val value = abs(samples.get(index++))
                        if (value > peak) peak = value
                    }
                    onAmplitude(peak)
                }
            }

            // 8-bit / 24-bit 等少见输出：放弃解析，界面回退占位波形。
            else -> Unit
        }
    }

    /** 把任意长度的分块数据重采样成固定桶数，每桶取覆盖范围内的最大值。 */
    private fun resample(source: List<Float>, buckets: Int): FloatArray {
        val result = FloatArray(buckets)
        for (i in 0 until buckets) {
            val start = (i.toLong() * source.size / buckets).toInt()
            val end = (((i + 1).toLong() * source.size / buckets).toInt())
                .coerceAtLeast(start + 1)
                .coerceAtMost(source.size)
            var peak = 0f
            for (j in start until end) {
                if (source[j] > peak) peak = source[j]
            }
            result[i] = peak
        }
        return result
    }

    /** 按 95 分位归一化：偶发的爆音不会把其余部分压成一条平线。 */
    private fun normalize(data: FloatArray): FloatArray {
        val sorted = data.copyOf()
        sorted.sort()
        val peak = sorted[((sorted.size - 1) * 0.95f).toInt()].coerceAtLeast(1f / 32768f)
        for (i in data.indices) {
            data[i] = (data[i] / peak).coerceIn(0f, 1f)
        }
        return data
    }
}
