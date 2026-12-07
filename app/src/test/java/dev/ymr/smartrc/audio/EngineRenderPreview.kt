package dev.ymr.smartrc.audio

import java.io.ByteArrayOutputStream
import java.io.File
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

/**
 * Not an assertion test: renders the engine through a simulated drive so the output
 * can be listened to. Writes a WAV under `build/audio-preview/`.
 *
 * Run with `./gradlew :app:testDebugUnitTest --tests '*EngineRenderPreview*'`.
 */
class EngineRenderPreview {

    @Test
    fun renderStartThenIdleThenDrive() {
        val outDir = File("build/audio-preview").apply { mkdirs() }
        val blockSamples = 882
        val block = ShortArray(blockSamples)
        val pcm = ByteArrayOutputStream()

        // 1) crank + catch
        val startState = EngineStart.State()
        var elapsed = 0L
        while (elapsed < EngineStart.DURATION_MS) {
            EngineStart.renderBlock(elapsed, block, startState)
            for (s in block) { pcm.write(s.toInt() and 0xFF); pcm.write((s.toInt() shr 8) and 0xFF) }
            elapsed += 20
        }

        // 2) idle for 2 s, then 3) drive away
        val state = EngineSynth.State()
        val model = ThrottleModel()
        for (b in 0 until 250) { // 5 s
            val t = b * 0.02
            val throttle = when {
                t < 2.0 -> 0f
                t < 3.2 -> ((t - 2.0) / 1.2).toFloat()
                t < 4.0 -> 1f
                else -> ((5.0 - t) / 1.0).toFloat().coerceAtLeast(0f)
            }
            model.update(throttle, dragBrake = false)
            EngineSynth.renderBlock(model.speed, 1f, block, state)
            for (s in block) { pcm.write(s.toInt() and 0xFF); pcm.write((s.toInt() shr 8) and 0xFF) }
        }

        File(outDir, "jeep-start-idle-drive.wav").writeBytes(
            wrapWav(pcm.toByteArray(), EngineSynth.SAMPLE_RATE, 1),
        )
    }

    @Test
    fun renderDriveCycle() {
        val outDir = File("build/audio-preview").apply { mkdirs() }

        // Scenario: idle 1 s, ramp to full over 1.5 s, hold 2 s, coast 2 s, idle 1 s.
        val model = ThrottleModel()
        val synth = EngineSynth.State()
        val totalSeconds = 7.5
        val blockSamples = 882 // 20 ms
        val blocks = (totalSeconds / 0.02).toInt()
        val pcm = ByteArrayOutputStream(blocks * blockSamples * 2)
        val block = ShortArray(blockSamples)

        for (b in 0 until blocks) {
            val t = b * 0.02
            val throttle = when {
                t < 1.0 -> 0f
                t < 2.5 -> ((t - 1.0) / 1.5).toFloat()
                t < 4.5 -> 1f
                t < 6.5 -> ((6.5 - t) / 2.0).toFloat() * 0.6f
                else -> 0f
            }
            model.update(throttle, dragBrake = t in 4.5..6.5)
            val gain = if (t < 0.15) (t / 0.15).toFloat() else 1f
            EngineSynth.renderBlock(model.speed, gain, block, synth)
            for (s in block) {
                pcm.write(s.toInt() and 0xFF)
                pcm.write((s.toInt() shr 8) and 0xFF)
            }
        }

        val wav = wrapWav(pcm.toByteArray(), EngineSynth.SAMPLE_RATE, 1)
        File(outDir, "jeep-drive-cycle.wav").writeBytes(wav)

        // A few steady-state snippets so timbre can be judged without the envelope.
        for ((name, speed) in listOf("idle" to 0f, "half" to 0.5f, "full" to 1f)) {
            val st = EngineSynth.State()
            val buf = ByteArrayOutputStream()
            val chunk = ShortArray(blockSamples)
            repeat(150) { // 3 s
                EngineSynth.renderBlock(speed, 1f, chunk, st)
                for (s in chunk) {
                    buf.write(s.toInt() and 0xFF)
                    buf.write((s.toInt() shr 8) and 0xFF)
                }
            }
            File(outDir, "jeep-$name.wav").writeBytes(
                wrapWav(buf.toByteArray(), EngineSynth.SAMPLE_RATE, 1),
            )
        }
    }

    private fun wrapWav(pcm: ByteArray, sampleRate: Int, channels: Int): ByteArray {
        val out = ByteArrayOutputStream()
        fun str(s: String) = out.write(s.toByteArray(Charsets.US_ASCII))
        fun le32(v: Int) = (0..3).forEach { out.write((v shr (8 * it)) and 0xFF) }
        fun le16(v: Int) = (0..1).forEach { out.write((v shr (8 * it)) and 0xFF) }

        str("RIFF"); le32(36 + pcm.size); str("WAVE")
        str("fmt "); le32(16); le16(1); le16(channels)
        le32(sampleRate); le32(sampleRate * channels * 2)
        le16(channels * 2); le16(16)
        str("data"); le32(pcm.size); out.write(pcm)
        return out.toByteArray()
    }

    /** Sanity check on a sine, proving the WAV writer itself is correct. */
    @Test
    fun wavHeaderIsWellFormed() {
        val n = 1000
        val pcm = ByteArray(n * 2)
        for (i in 0 until n) {
            val v = (sin(2 * PI * 440 * i / 44_100.0) * 12000).toInt()
            pcm[i * 2] = (v and 0xFF).toByte()
            pcm[i * 2 + 1] = ((v shr 8) and 0xFF).toByte()
        }
        val wav = wrapWav(pcm, 44_100, 1)
        check(String(wav, 0, 4, Charsets.US_ASCII) == "RIFF")
        check(String(wav, 8, 4, Charsets.US_ASCII) == "WAVE")
        check(String(wav, 36, 4, Charsets.US_ASCII) == "data")
        check(wav.size == 44 + pcm.size)
    }
}
