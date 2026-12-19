package expo.modules.vlcplayer.cast

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.view.Surface
import expo.modules.vlcplayer.VlcEngine
import java.io.IOException
import java.nio.ByteBuffer

/**
 * Converts a video the laptop browser cannot play into H.264 + AAC fragments for it: the phone decodes with its
 * hardware codecs and re-encodes, one worker thread driving extractor, decoders and encoders.
 *
 * The laptop reports how far ahead it has buffered, and conversion pauses above [MAX_BUFFER_AHEAD_MS], so a long
 * video neither runs ahead nor fills memory.
 */
internal class TranscodeSession(
  private val context: Context,
  private val media: CastMedia,
  private val startUs: Long,
  private val listener: Listener
) {
  interface Listener {
    /** The stream is ready: [mimeType] is what the page passes to MediaSource, followed by the init segment. */
    fun onInitSegment(mimeType: String, data: ByteArray)
    fun onFragment(data: ByteArray)
    fun onEnded()
    fun onError(message: String)
  }

  @Volatile
  private var running = false

  @Volatile
  private var bufferedAheadMs = 0L

  /** Laptops receiving this stream; each copy costs the same Wi-Fi again, so they share one budget. */
  @Volatile
  private var receiverCount = 1

  private var thread: Thread? = null

  fun start() {
    if (running) return
    running = true
    thread = Thread({ run() }, "cast-transcode").apply {
      isDaemon = true
      start()
    }
  }

  /**
   * Blocks until the worker has left its loop. The codecs are released by that worker, so returning earlier would
   * let a new session tear them down while this one is still using them.
   */
  fun stop() {
    running = false
    val worker = thread
    thread = null
    worker?.join(STOP_TIMEOUT_MS)
    if (worker != null && worker.isAlive) Log.w(TAG, "Converter did not stop in time")
  }

  fun setBufferedAhead(ms: Long) {
    bufferedAheadMs = ms
  }

  fun setReceiverCount(count: Int) {
    receiverCount = count.coerceAtLeast(1)
  }

  private fun run() {
    try {
      // The phone's own decoder fails on some files; the slower software one usually manages them.
      if (!attempt(softwareOnly = false) && running) {
        Log.i(TAG, "Retrying the conversion with a software decoder")
        attempt(softwareOnly = true)
      }
    } finally {
      running = false
    }
  }

  /** False when it failed before producing anything, which is worth retrying with another decoder. */
  private fun attempt(softwareOnly: Boolean): Boolean {
    var pipeline: Pipeline? = null
    // Filled by the Pipeline as it creates things, so a constructor that fails half-way can still be cleaned up.
    val opened = ArrayList<Any>()
    return try {
      pipeline = Pipeline(context, media, startUs, softwareOnly, opened)
      pipeline.run()
      // A converter stopped for a seek or a new video has not reached the end of anything.
      if (running) listener.onEnded()
      true
    } catch (e: IOException) {
      Log.w(TAG, "Conversion failed", e)
      if (running) listener.onError("The phone couldn't read this video for casting.")
      true
    } catch (e: RuntimeException) {
      // Stopping releases the codecs, so a call that lands just after that is the tear-down, not a failure.
      if (!running) {
        Log.i(TAG, "Converter stopped while working: ${e.message}")
        return true
      }
      if (!softwareOnly && pipeline?.producedOutput != true) {
        Log.w(TAG, "Converting failed before any picture came out", e)
        return false
      }
      Log.w(TAG, "Conversion failed", e)
      listener.onError("The phone couldn't convert this video.")
      true
    } finally {
      if (pipeline != null) pipeline.release() else releaseOpened(opened)
    }
  }

  /** Releases what a failed Pipeline constructor had created, newest first. Every call is safe on its own. */
  private fun releaseOpened(opened: List<Any>) {
    for (item in opened.asReversed()) {
      when (item) {
        is MediaCodec -> {
          runCatching { item.stop() }
          runCatching { item.release() }
        }
        is GlScaler -> runCatching { item.release() }
        is Surface -> runCatching { item.release() }
        is MediaExtractor -> runCatching { item.release() }
      }
    }
  }

  /** Everything that has to be released together; created and used on the worker thread only. */
  private inner class Pipeline(context: Context, media: CastMedia, startUs: Long, private val softwareOnly: Boolean, opened: MutableList<Any>) {
    /** Once anything has been encoded, a later failure is a real one rather than a codec that cannot open this file. */
    @Volatile
    var producedOutput = false
      private set

    private val extractor = MediaExtractor()
    private val videoTrack: Int
    private val audioTrack: Int
    private val videoDecoder: MediaCodec
    private val videoEncoder: MediaCodec
    private val encoderSurface: Surface
    private val scaler: GlScaler
    private val audioDecoder: MediaCodec?
    private val audioEncoder: MediaCodec?

    private var writer: Fmp4Writer? = null
    private var videoOutputFormat: MediaFormat? = null
    private var audioOutputFormat: MediaFormat? = null
    private val pendingVideo = mutableListOf<Fmp4Writer.Sample>()
    private val pendingAudio = mutableListOf<Fmp4Writer.Sample>()
    private var videoFragmentUs = 0L
    private var bitrate: BitrateController? = null
    private var extractorDone = false
    private var videoDecoderDone = false
    private var audioDecoderDone = false
    private var videoEncoderDone = false
    private var audioEncoderDone = false
    private val frameDurationUs: Long

    init {
      opened += extractor
      openSource(extractor, context, media)
      videoTrack = trackIndex(extractor, "video/")
      audioTrack = trackIndex(extractor, "audio/")
      if (videoTrack < 0) throw IOException("No video track in ${media.uri}")
      val videoFormat = extractor.getTrackFormat(videoTrack)
      val width = videoFormat.getInteger(MediaFormat.KEY_WIDTH)
      val height = videoFormat.getInteger(MediaFormat.KEY_HEIGHT)
      val frameRate = if (videoFormat.containsKey(MediaFormat.KEY_FRAME_RATE)) videoFormat.getInteger(MediaFormat.KEY_FRAME_RATE) else DEFAULT_FRAME_RATE
      frameDurationUs = 1_000_000L / frameRate.coerceIn(1, 120)

      // Converting at 720p rather than the source's own size is what keeps the phone comfortably ahead of playback.
      val (targetWidth, targetHeight) = targetSize(width, height)
      val encoderFormat = encoderFormat(targetWidth, targetHeight, frameRate)
      bitrate = BitrateController(encoderFormat.getInteger(MediaFormat.KEY_BIT_RATE), TARGET_AHEAD_MS)
      videoEncoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
      opened += videoEncoder
      videoEncoder.configure(encoderFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
      encoderSurface = videoEncoder.createInputSurface()
      opened += encoderSurface
      videoEncoder.start()
      scaler = GlScaler(encoderSurface, targetWidth, targetHeight)
      opened += scaler
      Log.i(TAG, "Converting ${width}x$height to ${targetWidth}x$targetHeight at $frameRate fps")

      // No speed hints on the decoder: MediaTek's H.264 decoder fails outright with them on some files.
      val videoMime = videoFormat.getString(MediaFormat.KEY_MIME)!!
      val decoderName = if (softwareOnly) softwareDecoderFor(videoMime) else null
      videoDecoder = if (decoderName != null) MediaCodec.createByCodecName(decoderName) else MediaCodec.createDecoderByType(videoMime)
      opened += videoDecoder
      videoDecoder.configure(videoFormat, scaler.inputSurface, null, 0)
      videoDecoder.start()
      extractor.selectTrack(videoTrack)

      if (audioTrack >= 0) {
        val audioFormat = extractor.getTrackFormat(audioTrack)
        audioDecoder = MediaCodec.createDecoderByType(audioFormat.getString(MediaFormat.KEY_MIME)!!)
        opened += audioDecoder
        audioDecoder.configure(audioFormat, null, null, 0)
        audioDecoder.start()
        extractor.selectTrack(audioTrack)
        audioEncoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        opened += audioEncoder
        audioEncoder.configure(
          aacFormat(
            audioFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE),
            audioFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
          ),
          null,
          null,
          MediaCodec.CONFIGURE_FLAG_ENCODE
        )
        audioEncoder.start()
      } else {
        audioDecoder = null
        audioEncoder = null
      }

      if (startUs > 0) extractor.seekTo(startUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
    }

    fun run() {
      val info = MediaCodec.BufferInfo()
      var startedAt = 0L
      var loggedAt = 0L
      var encodedFrames = 0L
      while (running && !finished()) {
        if (bufferedAheadMs > MAX_BUFFER_AHEAD_MS) {
          Thread.sleep(PACING_SLEEP_MS)
          drainEncoders(info)
          continue
        }
        // Nothing here blocks, so one slow step never holds up the others; the thread only sleeps when idle.
        var worked = false
        repeat(FEED_PER_PASS) { if (feedExtractor()) worked = true }
        if (drainVideoDecoder(info)) worked = true
        if (drainAudioDecoder(info)) worked = true
        val encoded = drainEncoders(info)
        if (encoded > 0) {
          worked = true
          encodedFrames += encoded
        }
        if (!worked) Thread.sleep(IDLE_SLEEP_MS)
        emitFragmentIfReady()

        // Conversion has to stay ahead of playback; this says by how much on this phone.
        val now = System.currentTimeMillis()
        if (startedAt == 0L && encodedFrames > 0) {
          startedAt = now
          loggedAt = now
        }
        bitrate?.update(bufferedAheadMs)?.let { target ->
          val shared = (target / receiverCount).coerceAtLeast(MIN_SHARED_BITRATE)
          Log.i(TAG, "Wi-Fi is keeping up with ${target / 1000} kbps; ${shared / 1000} kbps each for $receiverCount laptop(s)")
          videoEncoder.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, shared) })
        }
        if (startedAt > 0 && now - loggedAt >= STATS_INTERVAL_MS) {
          val seconds = (now - startedAt) / 1000.0
          Log.i(TAG, "Converted %d frames in %.1f s (%.1f fps), laptops buffered %d ms ahead"
            .format(encodedFrames, seconds, encodedFrames / seconds, bufferedAheadMs))
          loggedAt = now
        }
      }
      if (running) {
        emitFragment()
      }
    }

    private fun finished() = videoEncoderDone && (audioEncoder == null || audioEncoderDone)

    /** True when a sample moved; false when the source is done or no codec input buffer was free. */
    private fun feedExtractor(): Boolean {
      if (extractorDone) return false
      val trackIndex = extractor.sampleTrackIndex
      if (trackIndex < 0) {
        extractorDone = true
        queueEndOfStream(videoDecoder)
        audioDecoder?.let { queueEndOfStream(it) }
        return true
      }
      val codec = if (trackIndex == videoTrack) videoDecoder else audioDecoder ?: return false
      val index = codec.dequeueInputBuffer(0L)
      if (index < 0) return false
      val buffer = codec.getInputBuffer(index) ?: return false
      val size = extractor.readSampleData(buffer, 0)
      if (size < 0) {
        extractorDone = true
        codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
        return true
      }
      codec.queueInputBuffer(index, 0, size, extractor.sampleTime, 0)
      extractor.advance()
      return true
    }

    private fun queueEndOfStream(codec: MediaCodec) {
      val index = codec.dequeueInputBuffer(ENCODER_INPUT_TIMEOUT_US)
      if (index >= 0) codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
    }

    // Decoded frames go to the scaler, which redraws each one into the encoder at the size we encode.
    private fun drainVideoDecoder(info: MediaCodec.BufferInfo): Boolean {
      if (videoDecoderDone) return false
      val index = videoDecoder.dequeueOutputBuffer(info, 0L)
      if (index < 0) return false
      val endOfStream = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
      val render = info.size > 0
      videoDecoder.releaseOutputBuffer(index, render)
      if (render) scaler.drawFrame(info.presentationTimeUs)
      if (endOfStream) {
        videoDecoderDone = true
        videoEncoder.signalEndOfInputStream()
      }
      return true
    }

    private fun drainAudioDecoder(info: MediaCodec.BufferInfo): Boolean {
      val decoder = audioDecoder ?: return false
      val encoder = audioEncoder ?: return false
      if (audioDecoderDone) return false
      val index = decoder.dequeueOutputBuffer(info, 0L)
      if (index < 0) return false
      if (info.size > 0) {
        // Waiting for the encoder rather than dropping the sample: a dropped one is a gap in the sound.
        val encoderIndex = encoder.dequeueInputBuffer(ENCODER_INPUT_TIMEOUT_US)
        val output = decoder.getOutputBuffer(index)
        if (encoderIndex < 0) {
          decoder.releaseOutputBuffer(index, false)
          return true
        }
        encoder.getInputBuffer(encoderIndex)?.put(output)
        encoder.queueInputBuffer(encoderIndex, 0, info.size, info.presentationTimeUs, 0)
      }
      val endOfStream = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
      decoder.releaseOutputBuffer(index, false)
      if (endOfStream) {
        audioDecoderDone = true
        val encoderIndex = encoder.dequeueInputBuffer(ENCODER_INPUT_TIMEOUT_US)
        if (encoderIndex >= 0) encoder.queueInputBuffer(encoderIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
      }
      return true
    }

    /** Number of video frames taken from the encoder. */
    private fun drainEncoders(info: MediaCodec.BufferInfo): Int {
      var frames = 0
      while (drainEncoder(videoEncoder, info, video = true)) frames++
      audioEncoder?.let { encoder ->
        @Suppress("ControlFlowWithEmptyBody")
        while (drainEncoder(encoder, info, video = false)) {
        }
      }
      return frames
    }

    private fun drainEncoder(encoder: MediaCodec, info: MediaCodec.BufferInfo, video: Boolean): Boolean {
      if (video && videoEncoderDone) return false
      if (!video && audioEncoderDone) return false
      val index = encoder.dequeueOutputBuffer(info, 0L)
      if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
        if (video) videoOutputFormat = encoder.outputFormat else audioOutputFormat = encoder.outputFormat
        openWriterIfReady()
        return true
      }
      if (index < 0) return false
      val buffer = encoder.getOutputBuffer(index)
      val isConfig = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
      if (buffer != null && info.size > 0 && !isConfig) {
        val data = ByteArray(info.size)
        buffer.position(info.offset)
        buffer.get(data, 0, info.size)
        val keyframe = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
        val time = (info.presentationTimeUs - startUs).coerceAtLeast(0L)
        if (video) {
          producedOutput = true
          pendingVideo += Fmp4Writer.Sample(data, time, frameDurationUs, keyframe)
          videoFragmentUs += frameDurationUs
        } else {
          pendingAudio += Fmp4Writer.Sample(data, time, audioFrameDurationUs(), true)
        }
      }
      encoder.releaseOutputBuffer(index, false)
      if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
        if (video) videoEncoderDone = true else audioEncoderDone = true
      }
      return true
    }

    private fun audioFrameDurationUs(): Long {
      val format = audioOutputFormat ?: return 0L
      val sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(1)
      return AAC_SAMPLES_PER_FRAME * 1_000_000L / sampleRate
    }

    // The writer needs both encoders' formats, which arrive with their first output.
    private fun openWriterIfReady() {
      if (writer != null) return
      val video = videoOutputFormat ?: return
      if (audioEncoder != null && audioOutputFormat == null) return
      val created = Fmp4Writer(video, audioOutputFormat)
      writer = created
      listener.onInitSegment(created.mimeType(), created.initSegment())
    }

    private fun emitFragmentIfReady() {
      if (videoFragmentUs >= FRAGMENT_US) emitFragment()
    }

    private fun emitFragment() {
      val current = writer ?: return
      if (pendingVideo.isEmpty() && pendingAudio.isEmpty()) return
      val data = current.fragment(pendingVideo.toList(), pendingAudio.toList())
      pendingVideo.clear()
      pendingAudio.clear()
      videoFragmentUs = 0L
      listener.onFragment(data)
    }

    fun release() {
      runCatching { videoDecoder.stop() }
      runCatching { videoDecoder.release() }
      // After the decoder, so nothing is still drawing into it.
      runCatching { scaler.release() }
      runCatching { videoEncoder.stop() }
      runCatching { videoEncoder.release() }
      runCatching { encoderSurface.release() }
      audioDecoder?.let {
        runCatching { it.stop() }
        runCatching { it.release() }
      }
      audioEncoder?.let {
        runCatching { it.stop() }
        runCatching { it.release() }
      }
      runCatching { extractor.release() }
    }
  }

  companion object {
    private const val TAG = "TranscodeSession"
    private const val ENCODER_INPUT_TIMEOUT_US = 20_000L
    private const val FRAGMENT_US = 1_000_000L
    // A cushion for the laptop, so a slow moment in conversion does not stop playback.
    private const val MAX_BUFFER_AHEAD_MS = 25_000L
    private const val PACING_SLEEP_MS = 50L
    private const val IDLE_SLEEP_MS = 2L
    private const val FEED_PER_PASS = 4
    private const val STATS_INTERVAL_MS = 5_000L
    /** How far ahead the laptop should stay; the bitrate follows whether it manages. */
    private const val TARGET_AHEAD_MS = 8_000L
    /** However many laptops watch, the picture never drops below this. */
    private const val MIN_SHARED_BITRATE = 700_000
    private const val STOP_TIMEOUT_MS = 2_000L
    private const val DEFAULT_FRAME_RATE = 30
    private const val AAC_SAMPLES_PER_FRAME = 1024L
    private const val AUDIO_BITRATE = 160_000
    private const val I_FRAME_INTERVAL_S = 2
    private const val MAX_OPERATING_RATE = 240
    private const val TARGET_LONG_SIDE = 1280.0
    private const val TARGET_SHORT_SIDE = 720.0

    /** Beyond this the phone's decoder is the limit, whatever we do with the picture afterwards. */
    const val MAX_PIXELS = 3840 * 2160

    fun openSource(extractor: MediaExtractor, context: Context, media: CastMedia) {
      val uri = Uri.parse(media.uri)
      if (uri.scheme.equals("content", ignoreCase = true)) {
        val descriptor = VlcEngine.openContentDescriptor(context, uri) ?: throw IOException("Cannot open ${media.uri}")
        descriptor.use { extractor.setDataSource(it.fileDescriptor) }
      } else {
        extractor.setDataSource(uri.path ?: media.uri)
      }
    }

    /** A decoder that runs on the processor rather than the phone's video hardware, or null when there is none. */
    private fun softwareDecoderFor(mime: String): String? =
      try {
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.firstOrNull { info ->
          !info.isEncoder && info.supportedTypes.any { it.equals(mime, ignoreCase = true) } && !info.isHardwareAccelerated
        }?.name
      } catch (e: RuntimeException) {
        Log.w(TAG, "Could not list decoders", e)
        null
      }

    fun trackIndex(extractor: MediaExtractor, prefix: String): Int {
      for (index in 0 until extractor.trackCount) {
        val mime = extractor.getTrackFormat(index).getString(MediaFormat.KEY_MIME) ?: continue
        if (mime.startsWith(prefix)) return index
      }
      return -1
    }

    private fun encoderFormat(width: Int, height: Int, frameRate: Int): MediaFormat =
      MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
        setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
        setInteger(MediaFormat.KEY_BIT_RATE, bitrateFor(width, height))
        setInteger(MediaFormat.KEY_FRAME_RATE, frameRate)
        setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, I_FRAME_INTERVAL_S)
        setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileHigh)
        // Ask the hardware to run flat out rather than at playback speed, so conversion stays ahead.
        setInteger(MediaFormat.KEY_PRIORITY, 0)
        setInteger(MediaFormat.KEY_OPERATING_RATE, MAX_OPERATING_RATE)
      }

    private fun aacFormat(sampleRate: Int, channels: Int): MediaFormat =
      MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, channels).apply {
        setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
        setInteger(MediaFormat.KEY_BIT_RATE, AUDIO_BITRATE)
      }

    /** About 6 Mbps for 1080p, scaled by pixel count and kept within a sensible range. */
    private fun bitrateFor(width: Int, height: Int): Int =
      (6_000_000L * width * height / (1920 * 1080)).toInt().coerceIn(1_500_000, 8_000_000)

    /**
     * What to encode at: 720p-class, keeping the shape of the original and never scaling a smaller video up.
     * Encoders want even numbers.
     */
    fun targetSize(width: Int, height: Int): Pair<Int, Int> {
      val longest = maxOf(width, height).toDouble()
      val shortest = minOf(width, height).toDouble()
      val scale = minOf(1.0, TARGET_LONG_SIDE / longest, TARGET_SHORT_SIDE / shortest)
      if (scale >= 1.0) return width to height
      return ((width * scale).toInt() / 2 * 2) to ((height * scale).toInt() / 2 * 2)
    }
  }
}
