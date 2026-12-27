// From tiny-ava (https://github.com/mallahyari/tiny-ava), commit 188fd27, file engine/TinyAvaEngine.kt.
// Copyright tiny-ava authors. Apache License 2.0 (app/src/main/assets/licenses/).
// Changes for Kavir Assistant: only the voices Parisa and Mana (plus the model's English voice for
// English words), no screen-reader keyboard path or user dictionary, no Android dependency, closeable.

package com.kavir.assistant.voice

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.Closeable
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer
import kotlin.math.abs

/** The two Persian voices inside tiny-ava-v2.onnx. */
enum class AvaVoice(val onnxId: Long) {
    PARISA(0L),
    MANA(2L);

    companion object {
        fun of(name: String?): AvaVoice = values().firstOrNull { it.name == name } ?: PARISA
    }
}

/**
 * Text to 24 kHz audio, fully on the phone. Blocking; one caller at a time (the methods are
 * synchronized). [models] holds the three .onnx files.
 */
class AvaEngine(models: File, private val english: EnglishPhonemizer) : Closeable {

    private val env: OrtEnvironment = OrtEnvironment.getEnvironment()
    private val g2pEncoder: OrtSession
    private val g2pDecoder: OrtSession
    private val tts: OrtSession
    private var closed = false

    init {
        val options = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(Runtime.getRuntime().availableProcessors().coerceIn(2, 4))
            setInterOpNumThreads(1)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        }
        try {
            g2pEncoder = env.createSession(File(models, "g2p_encoder.onnx").absolutePath, options)
            g2pDecoder = env.createSession(File(models, "g2p_decoder.onnx").absolutePath, options)
            tts = env.createSession(File(models, "tiny-ava-v2.onnx").absolutePath, options)
        } finally {
            options.close()
        }
    }

    /**
     * One sentence, Persian, English or mixed. [speed] 0.6 to 2.0: the model itself covers up to 1.3,
     * the rest is pitch-preserving time stretching.
     */
    @Synchronized
    fun synthesize(sentence: String, voice: AvaVoice, speed: Float, isCancelled: () -> Boolean = { false }): FloatArray {
        check(!closed) { "The voice engine is closed" }
        val target = speed.coerceIn(0.6f, 2.0f)
        val neural = target.coerceIn(0.75f, 1.3f)
        val parts = ArrayList<FloatArray>()
        for (span in LanguageSpanSplitter.split(sentence)) {
            if (isCancelled()) return FloatArray(0)
            val part = when (span.lang) {
                LanguageSpanSplitter.Lang.FA -> persian(span.text, voice, neural, isCancelled)
                LanguageSpanSplitter.Lang.EN -> englishSpan(span.text, neural)
            }
            if (part.isEmpty()) continue
            if (parts.isNotEmpty()) parts.add(FloatArray(SAMPLE_RATE * 55 / 1000))
            parts.add(part)
        }
        var wave = FloatArray(parts.sumOf { it.size })
        var at = 0
        for (p in parts) {
            p.copyInto(wave, at)
            at += p.size
        }
        if (abs(target / neural - 1f) >= 0.02f && wave.isNotEmpty()) {
            wave = SonicTimeStretch.changeSpeed(wave, SAMPLE_RATE, target / neural)
        }
        return limitPeak(wave)
    }

    private fun persian(text: String, voice: AvaVoice, speed: Float, isCancelled: () -> Boolean): FloatArray {
        // English words are read by the English voice, so no word substitution here.
        val normalized = PersianTextNormalizer.normalize(text, convertEnglishUi = false)
        if (normalized.isBlank()) return FloatArray(0)
        val chunks = PersianPhonemeMapper.splitPunctChunks(PersianTextNormalizer.ensureTerminalMark(normalized))
        val assembled = ArrayList<Pair<Boolean, Any>>()
        for ((isPunct, piece) in chunks) {
            if (isCancelled()) return FloatArray(0)
            if (isPunct) assembled.add(true to piece)
            else assembled.add(false to PersianPhonemeMapper.repr1ToWords(runG2pClause(piece, isCancelled)))
        }
        val tokens = PersianPhonemeMapper.buildTokenSequence(assembled) ?: return FloatArray(0)
        if (tokens.tokenIds.size > MAX_TOKENS || isCancelled()) return FloatArray(0)
        return runTtsOnnx(tts, tokens.tokenIds, tokens.stressIds, voice.onnxId, speed, 0f, PITCH_RANGE)
    }

    private fun englishSpan(text: String, speed: Float): FloatArray {
        val tokens = english.phonemize(text) ?: return FloatArray(0)
        if (tokens.tokenIds.size > MAX_TOKENS) return FloatArray(0)
        // Voice 3 is the model's English speaker (the Persian speakers have no English).
        return runTtsOnnx(tts, tokens.tokenIds, tokens.stressIds, 3L, speed, 0f, PITCH_RANGE)
    }

    /** Run persian-g2p-tiny (ByT5 ONNX) greedily on one Persian clause -> Repr. 1 ASCII phonemes. */
    private fun runG2pClause(clause: String, isCancelled: () -> Boolean): String {
        val enc = g2pEncoder
        val dec = g2pDecoder

        val inIds = PersianPhonemeMapper.byt5Encode(clause)
        val srcLen = inIds.size.toLong()
        val attn = LongArray(inIds.size) { 1L }

        val inTensor = OnnxTensor.createTensor(env, LongBuffer.wrap(inIds), longArrayOf(1L, srcLen))
        val attnTensor = OnnxTensor.createTensor(env, LongBuffer.wrap(attn), longArrayOf(1L, srcLen))
        val encOut = try {
            enc.run(mapOf("input_ids" to inTensor, "attention_mask" to attnTensor))
        } finally {
            inTensor.close()
        }

        val encHidden = encOut.get("encoder_hidden_states").get() as OnnxTensor
        val decIds = ArrayList<Int>(96).apply { add(0) }

        try {
            for (step in 0 until MAX_G2P_LEN) {
                if (isCancelled()) break
                val dArr = LongArray(decIds.size) { decIds[it].toLong() }
                val dTensor = OnnxTensor.createTensor(
                    env,
                    LongBuffer.wrap(dArr),
                    longArrayOf(1L, dArr.size.toLong()),
                )
                val nextId = try {
                    dec.run(
                        mapOf(
                            "decoder_input_ids" to dTensor,
                            "encoder_hidden_states" to encHidden,
                            "encoder_attention_mask" to attnTensor,
                        )
                    ).use { decOut ->
                        val logitsTensor = decOut.get("logits").get() as OnnxTensor
                        val vocab = logitsTensor.info.shape[2].toInt()
                        val fb = logitsTensor.floatBuffer
                        val offset = (decIds.size - 1) * vocab
                        var bestIdx = 0
                        var bestVal = Float.NEGATIVE_INFINITY
                        for (v in 0 until vocab) {
                            val value = fb.get(offset + v)
                            if (value > bestVal) {
                                bestVal = value
                                bestIdx = v
                            }
                        }
                        bestIdx
                    }
                } finally {
                    dTensor.close()
                }
                if (nextId == 1) break
                decIds.add(nextId)
            }
        } finally {
            encOut.close()
            attnTensor.close()
        }
        return PersianPhonemeMapper.byt5Decode(decIds.subList(1, decIds.size))
    }

    private fun runTtsOnnx(
        session: OrtSession,
        tokenIds: LongArray,
        stressIds: LongArray,
        voiceId: Long,
        speed: Float,
        pitchShift: Float,
        pitchRange: Float,
    ): FloatArray {
        val n = tokenIds.size.toLong()

        val tTokens = OnnxTensor.createTensor(env, LongBuffer.wrap(tokenIds), longArrayOf(1L, n))
        val tStress = OnnxTensor.createTensor(env, LongBuffer.wrap(stressIds), longArrayOf(1L, n))
        val tVoice = OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(voiceId)), longArrayOf(1L))
        val tSpeed = OnnxTensor.createTensor(env, FloatBuffer.wrap(floatArrayOf(speed)), longArrayOf(1L))
        val tPitch = OnnxTensor.createTensor(env, FloatBuffer.wrap(floatArrayOf(pitchShift)), longArrayOf(1L))
        val tRange = OnnxTensor.createTensor(env, FloatBuffer.wrap(floatArrayOf(pitchRange)), longArrayOf(1L))

        return try {
            session.run(
                mapOf(
                    "tokens" to tTokens,
                    "stress" to tStress,
                    "voice" to tVoice,
                    "speed" to tSpeed,
                    "pitch_shift" to tPitch,
                    "pitch_range" to tRange,
                )
            ).use { out ->
                val audioTensor = out.get("audio").get() as OnnxTensor
                val fb = audioTensor.floatBuffer
                val result = FloatArray(fb.remaining())
                fb.get(result)
                result
            }
        } finally {
            tTokens.close()
            tStress.close()
            tVoice.close()
            tSpeed.close()
            tPitch.close()
            tRange.close()
        }
    }

    private fun limitPeak(wave: FloatArray): FloatArray {
        var maxAbs = 0f
        for (x in wave) {
            val a = abs(x)
            if (a > maxAbs) maxAbs = a
        }
        if (maxAbs <= PEAK || maxAbs == 0f) return wave
        val scale = PEAK / maxAbs
        return FloatArray(wave.size) { wave[it] * scale }
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        g2pEncoder.close()
        g2pDecoder.close()
        tts.close()
    }

    companion object {
        const val SAMPLE_RATE = 24_000
        private const val MAX_G2P_LEN = 256
        private const val MAX_TOKENS = 512
        private const val PEAK = 0.99f
        private const val PITCH_RANGE = 1.05f
    }
}
