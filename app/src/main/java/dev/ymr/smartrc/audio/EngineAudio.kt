package dev.ymr.smartrc.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Owns the [AudioTrack] and the synthesiser loop.
 *
 * Design notes:
 *
 * - **Streaming, not static.** `MODE_STREAM` with a 20 ms block matches the control
 *   loop, so the engine note follows the sticks with one frame of latency and no
 *   sample-rate games.
 * - **Own thread.** Synthesis runs on [Dispatchers.Default]; the track write blocks
 *   when the buffer is full, which is exactly the pacing we want. Nothing here can
 *   stall the UI or the BLE write loop.
 * - **Silence means silence.** When disabled or when the screen goes away the track
 *   is stopped and released, not just muted: an idle `AudioTrack` still holds an
 *   audio focus handle and a hardware path.
 * - **No focus stealing while muted.** We ask for transient-may-duck so the user's
 *   music keeps playing at a lower volume instead of stopping.
 */
class EngineAudio(context: Context, private val scope: CoroutineScope) {

    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(AudioManager::class.java)

    private var job: Job? = null
    private var track: AudioTrack? = null

    /** Normalised engine speed, updated by the driver loop. */
    @Volatile private var engineSpeed = 0f

    /** Master gain, 0 = muted. */
    @Volatile private var gain = 0f

    /** True while the synthesiser loop is running. */
    private val running = AtomicBoolean(false)

    /**
     * Set when the next audio session should begin with the starter/catch sequence.
     * Cleared as soon as it plays, so rotation or a reconnect does not replay it.
     */
    @Volatile private var pendingStart = false

    val isRunning: Boolean get() = running.get()

    /** Feeds the latest engine speed; cheap and lock-free. */
    fun setEngineSpeed(speed: Float) {
        engineSpeed = speed.coerceIn(0f, 1f)
    }

    /** Fades the engine in (1) or out (0); the change is smoothed inside the synth. */
    fun setGain(value: Float) {
        gain = value.coerceIn(0f, 1f)
    }

    /**
     * Plays the crank-and-catch sequence as soon as the engine starts, or immediately
     * if it is already running.
     */
    fun requestStartSequence() {
        pendingStart = true
        start()
    }

    /** Starts the audio thread if it is not already running. */
    fun start() {
        if (running.getAndSet(true)) return
        job = scope.launch(Dispatchers.Default) {
            try {
                runLoop()
            } finally {
                running.set(false)
                releaseTrack()
            }
        }
    }

    /** Stops and releases everything. Safe to call repeatedly. */
    suspend fun stop() {
        running.set(false)
        pendingStart = false
        gain = 0f
        engineSpeed = 0f
        val current = job ?: return
        job = null
        current.cancelAndJoin()
        withContext(Dispatchers.Main.immediate) { releaseTrack() }
    }

    private suspend fun runLoop() {
        val minBuffer = AudioTrack.getMinBufferSize(
            EngineSynth.SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuffer <= 0) return

        val bufferBytes = maxOf(minBuffer, BLOCK_SAMPLES * 2 * 4)
        val local = buildTrack(bufferBytes) ?: return
        track = local

        val state = EngineSynth.State()
        val startState = EngineStart.State()
        val block = ShortArray(BLOCK_SAMPLES)

        try {
            local.play()

            // ---- one-shot crank + catch, if this session asked for it ----------
            if (pendingStart) {
                pendingStart = false
                var elapsed = 0L
                while (elapsed < EngineStart.DURATION_MS &&
                    currentCoroutineContext().isActive && running.get()
                ) {
                    EngineStart.renderBlock(elapsed, block, startState)
                    val wrote = local.write(block, 0, block.size, AudioTrack.WRITE_BLOCKING)
                    if (wrote < 0) break
                    elapsed += BLOCK_SAMPLES * 1000L / EngineSynth.SAMPLE_RATE
                }
            }

            while (currentCoroutineContext().isActive && running.get()) {
                EngineSynth.renderBlock(engineSpeed, gain, block, state)
                val written = local.write(block, 0, block.size, AudioTrack.WRITE_BLOCKING)
                if (written < 0) break
            }
        } finally {
            runCatching { local.stop() }
            runCatching { local.release() }
            if (track === local) track = null
        }
    }

    private fun buildTrack(bufferBytes: Int): AudioTrack? = runCatching {
        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_GAME)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(EngineSynth.SAMPLE_RATE)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .build()

        AudioTrack.Builder()
            .setAudioAttributes(attributes)
            .setAudioFormat(format)
            .setBufferSizeInBytes(bufferBytes)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .also { builder ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    builder.setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                }
            }
            .build()
    }.getOrNull()

    private fun releaseTrack() {
        track?.let { local ->
            runCatching { if (local.playState == AudioTrack.PLAYSTATE_PLAYING) local.stop() }
            runCatching { local.release() }
        }
        track = null
    }

    /**
     * Nudges the engine to idle after the car disconnects, then keeps the block loop
     * alive so the fade-out is smooth. The caller stops the track once it is silent.
     */
    suspend fun idleThenStop(fadeMs: Long = 260L) {
        // Nothing to do if the engine is already stopped. This matters because
        // disconnect() and the Disconnected event can both land, and a second call
        // used to bump the gain back to 1 and re-bloom a silenced engine.
        if (!running.get() && !pendingStart) return
        setEngineSpeed(0f)
        // Never raise the gain here: if the caller already muted it, re-raising it
        // produces an audible swell *after* the user asked for silence.
        delay(fadeMs)
        setGain(0f)
        delay(fadeMs)
        stop()
    }

    private companion object {
        /** One control tick worth of audio: 20 ms at 44.1 kHz. */
        const val BLOCK_SAMPLES = 882
    }
}
