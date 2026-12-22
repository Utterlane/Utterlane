package io.github.lrq3000.utterlane.asr

enum class ModelBackend { SHERPA, CRISP, TRANSCRIBE_CPP, WHISTLE }

/** Shared description used by onboarding; the catalog is the single source of truth for every surface. */
enum class ModelExplanation { ULTRA_Q8, ULTRA_Q4, REDUX, REDUX_LARGER, REDUX_TQ1, WHISTLE, ORIGINAL, COHERE, COHERE_NANO, CURRENT }

/** RAM-aware recommendation bucket. Tiers are catalog metadata, never a second hand-maintained model list. */
enum class ModelTier { COMPACT, BALANCED, FULL }

data class ModelArtifact(val url: String, val localName: String, val bytes: Long, val sha256: String?)
/**
 * One installable model variant. [license] is stored with the entry rather than
 * fetched from the Hub: the native catalog must answer readiness, RAM
 * recommendation and licensing questions with no network at all.
 */
data class ModelDefinition(
    val id: String,
    val name: String,
    val backend: ModelBackend,
    val artifacts: List<ModelArtifact>,
    val primaryFile: String = "model.gguf",
    val codecFile: String? = null,
    val license: String = "",
    /** Explicit CrispASR session backend name; null lets the generic session dispatcher auto-detect. */
    val crispSessionBackend: String? = null,
    /** Shorter label for onboarding; null reuses [name] so a new catalog entry always renders. */
    val onboardingName: String? = null,
    val explanation: ModelExplanation = ModelExplanation.CURRENT,
    val tier: ModelTier? = null,
) {
    val isCustom: Boolean get() = id.startsWith("custom-")
    /**
     * Built-in Cohere models and user-added models share the generic CrispASR
     * session path; existing Parakeet entries keep their direct wrapper.
     */
    val crispUsesSession: Boolean get() = isCustom || crispSessionBackend != null
    /**
     * Session/raw-text backends receive only the non-overlapping owned audio so
     * the authoritative transcript cannot repeat across window boundaries.
     */
    val usesOwnedAudio: Boolean get() = isCustom || backend == ModelBackend.WHISTLE || crispUsesSession
    /** Direct CrispASR Parakeet handles expose the local-attention Precise path. */
    val supportsPrecise: Boolean get() = backend == ModelBackend.CRISP && !crispUsesSession
    val supportsAutomaticSpeakerAlignment: Boolean get() = backend != ModelBackend.WHISTLE
    val downloadBytes: Long get() = artifacts.sumOf { it.bytes }
    /** Upstream file name, used by folder imports and to show provenance. */
    val remoteFileName: String get() = artifacts.firstOrNull()?.url?.substringAfterLast('/')?.substringBefore('?').orEmpty()
    // Storage belongs to model identity, not the first-launch default. Preserve
    // the original ONNX location and share this rule with the isolated worker.
    val relativeDirectory: String get() = if (id == "parakeet-v3") id else "models/$id"
}

/** Immutable, verified upstream artifacts. Names and sizes refer to this runtime's files. */
object ModelCatalog {
    /** Upstream NVIDIA Parakeet checkpoints and the converted GGUF families are CC-BY-4.0. */
    const val PARAKEET_LICENSE = "CC-BY-4.0"
    const val COHERE_LICENSE = "Apache-2.0"
    const val COHERE_V2_BACKEND = "cohere_v2"
    private const val BASE = "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8/resolve/main"
    val PARAKEET_V3 = ModelDefinition("parakeet-v3", "NVIDIA Parakeet v3 · ONNX INT8", ModelBackend.SHERPA, listOf(
        ModelArtifact("$BASE/encoder.int8.onnx", "encoder.onnx", 652184281, "acfc2b4456377e15d04f0243af540b7fe7c992f8d898d751cf134c3a55fd2247"),
        ModelArtifact("$BASE/decoder.int8.onnx", "decoder.onnx", 11845275, "179e50c43d1a9de79c8a24149a2f9bac6eb5981823f2a2ed88d655b24248db4e"),
        ModelArtifact("$BASE/joiner.int8.onnx", "joiner.onnx", 6355277, "3164c13fc2821009440d20fcb5fdc78bff28b4db2f8d0f0b329101719c0948b3"),
        ModelArtifact("$BASE/tokens.txt", "tokens.txt", 93939, null)),
        license = PARAKEET_LICENSE, onboardingName = "Parakeet v3", explanation = ModelExplanation.ORIGINAL)
    private fun gguf(
        family: String, quant: String, size: Long, hash: String,
        onboardingName: String? = null,
        explanation: ModelExplanation = ModelExplanation.CURRENT,
        tier: ModelTier? = null,
    ) = ModelDefinition(
        "parakeet-$family-$quant", "Moondream Parakeet ${family.replaceFirstChar { it.uppercase() }} · ${quant.uppercase()}", ModelBackend.CRISP,
        listOf(ModelArtifact("https://huggingface.co/cstr/parakeet-$family-GGUF/resolve/main/parakeet-$family-$quant.gguf", "model.gguf", size, hash)),
        license = PARAKEET_LICENSE, onboardingName = onboardingName, explanation = explanation, tier = tier)
    val ULTRA_Q8 = gguf("ultra", "q8_0", 674342400, "ebf1186c3dc7e77f71877a5380a73e39d5c0aaf5cb55e65e56b077b1b2aacef1",
        onboardingName = "Parakeet Ultra Q8", explanation = ModelExplanation.ULTRA_Q8, tier = ModelTier.FULL)
    val ULTRA_Q4 = gguf("ultra", "q4_k", 402226496, "09bb4a91da4c14f158ad01829b9bb3d81eedc85156d884e9a9c483dfe09238c6",
        onboardingName = "Parakeet Ultra Q4", explanation = ModelExplanation.ULTRA_Q4, tier = ModelTier.BALANCED)
    val REDUX_Q8 = gguf("redux", "q8_0", 674342400, "606135796d55fd64b5baeb21966b3fcb469b61e6950ba2e0f9269c49cc734ff2",
        explanation = ModelExplanation.REDUX_LARGER)
    val REDUX_Q4 = gguf("redux", "q4_k", 402226496, "c07c7a0c76aa573334df88afc3a0c3bed45f90a35f09c22979e811078be30e6d",
        explanation = ModelExplanation.REDUX_LARGER)
    val REDUX_Q2 = ModelDefinition(
        "parakeet-redux-q2_0", "Moondream Parakeet Redux · Q2_0", ModelBackend.CRISP,
        listOf(ModelArtifact(
            "https://huggingface.co/cstr/parakeet-redux-GGUF/resolve/da543757/parakeet-redux-q2_0.gguf",
            "model.gguf", 217248256,
            "227c2a59d5bb7f543edfe40fda44b380c8e7100f2409468029be99fc9b0caaf9"
        )), license = PARAKEET_LICENSE, onboardingName = "Parakeet Redux Q2_0",
        explanation = ModelExplanation.REDUX, tier = ModelTier.COMPACT
    )
    val DEFAULT = ULTRA_Q8

    // Keep TQ1 supported while its custom ggml patch and second engine are sustainable. If either becomes disproportionately costly, replace this option with Q2_0 on CrispASR and plan a data-safe migration.
    val REDUX_TERNARY = ModelDefinition(
        "parakeet-redux-tq1-q8-native",
        "Moondream Parakeet Redux · TQ1_Q8_0 · transcribe.cpp",
        ModelBackend.TRANSCRIBE_CPP,
        listOf(ModelArtifact(
            "https://huggingface.co/Nairod785/parakeet-redux-gguf/resolve/87cbc354ce32bc9fe144b5b7bcdd9c68538907a9/parakeet-redux-0.6b-TQ1_Q8_0.gguf",
            "model.gguf", 159121504,
            "74f43ba852479e86e29df92cdbc89aa8215c7e8070f711be424ff466415b6184"
        )), license = PARAKEET_LICENSE, onboardingName = "Parakeet Redux TQ1", explanation = ModelExplanation.REDUX_TQ1
    )
    val WHISTLE = ModelDefinition("whistle", "Whistle · CPU", ModelBackend.WHISTLE, listOf(
        ModelArtifact(
            "https://huggingface.co/Cactus-Compute/whistle/resolve/88cb00eeb8928ddbcd410b491584f938ba030b07/whistle.cact",
            "whistle.cact", 16919407, "b6e02f048568ac5d01a2042556c658061e699acbc0aa2a1439f52f3d461dffeb"
        )
    ), primaryFile = "whistle.cact", license = "Apache-2.0", onboardingName = "Whistle", explanation = ModelExplanation.WHISTLE)

    private const val COHERE_2_REVISION = "22225efed010d41d55c7b6e188111088fab07be4"
    private const val COHERE_NANO_REVISION = "e6ea048e799a67d0d41085ccb48d72f34a6aaecb"
    private const val COHERE_2_BASE = "https://huggingface.co/cstr/cohere-transcribe-2.0-GGUF/resolve/$COHERE_2_REVISION"
    private const val COHERE_NANO_BASE = "https://huggingface.co/cstr/cohere-transcribe-2.0-nano-GGUF/resolve/$COHERE_NANO_REVISION"

    private fun cohere(
        id: String, name: String, base: String, fileName: String, bytes: Long, sha256: String,
        explanation: ModelExplanation,
    ) = ModelDefinition(
        id, name, ModelBackend.CRISP,
        listOf(ModelArtifact("$base/$fileName", "model.gguf", bytes, sha256)),
        license = COHERE_LICENSE,
        crispSessionBackend = COHERE_V2_BACKEND,
        explanation = explanation,
    )

    val COHERE_2_Q8 = cohere("cohere-transcribe-2-q8_0", "Cohere Transcribe 2 · Q8_0", COHERE_2_BASE,
        "cohere-transcribe-2-q8_0.gguf", 2313732064L, "4f9e7fa9b5af1f4f993d6984f2218ffa38502a8578dc821f99aecefbea561820", ModelExplanation.COHERE)
    val COHERE_2_Q6 = cohere("cohere-transcribe-2-q6_k", "Cohere Transcribe 2 · Q6_K", COHERE_2_BASE,
        "cohere-transcribe-2-q6_k.gguf", 1799415776L, "ec82474c15aaa0b071b58fdb94fb989224fd4d44b1916dbcd0038b8d11a35fc9", ModelExplanation.COHERE)
    val COHERE_2_Q5 = cohere("cohere-transcribe-2-q5_k", "Cohere Transcribe 2 · Q5_K", COHERE_2_BASE,
        "cohere-transcribe-2-q5_k.gguf", 1517371360L, "f13ebce25f139a2cff7055b185a54238bc63f47f849ca41cedc5592a9761bb41", ModelExplanation.COHERE)
    val COHERE_2_Q4 = cohere("cohere-transcribe-2-q4_k", "Cohere Transcribe 2 · Q4_K", COHERE_2_BASE,
        "cohere-transcribe-2-q4_k.gguf", 1251917792L, "1d20179c4e6a1025b88be8b688e0fd3889064d81e78ba035c5dc9d1e1a722960", ModelExplanation.COHERE)
    val COHERE_NANO_Q8 = cohere("cohere-transcribe-2-nano-q8_0", "Cohere Transcribe 2 Nano · Q8_0", COHERE_NANO_BASE,
        "cohere-transcribe-2-nano-q8_0.gguf", 504498240L, "190d17c4cc5eb57cea55d4b8dae41ec1c033c6f7e8a7bd1efcd526d0cc4e9037", ModelExplanation.COHERE_NANO)
    val COHERE_NANO_Q6 = cohere("cohere-transcribe-2-nano-q6_k", "Cohere Transcribe 2 Nano · Q6_K", COHERE_NANO_BASE,
        "cohere-transcribe-2-nano-q6_k.gguf", 397520960L, "77919e89a45e898e34c73c91a2cecf1d7376ff7aed42422776596a3b3753a968", ModelExplanation.COHERE_NANO)
    val COHERE_NANO_Q5 = cohere("cohere-transcribe-2-nano-q5_k", "Cohere Transcribe 2 Nano · Q5_K", COHERE_NANO_BASE,
        "cohere-transcribe-2-nano-q5_k.gguf", 338856000L, "3382370e11f8bc6bf69e98873af20fc8fdb04f30bdc57521640f740405f5acbe", ModelExplanation.COHERE_NANO)
    val COHERE_NANO_Q4 = cohere("cohere-transcribe-2-nano-q4_k", "Cohere Transcribe 2 Nano · Q4_K", COHERE_NANO_BASE,
        "cohere-transcribe-2-nano-q4_k.gguf", 283641920L, "8371a9b6f043166d2775094de78bf070f949959abb5739be247c5300b8deb3b6", ModelExplanation.COHERE_NANO)

    val models = listOf(
        PARAKEET_V3, DEFAULT, REDUX_Q2, REDUX_Q8, ULTRA_Q4, REDUX_Q4, REDUX_TERNARY, WHISTLE,
        COHERE_2_Q8, COHERE_2_Q6, COHERE_2_Q5, COHERE_2_Q4,
        COHERE_NANO_Q8, COHERE_NANO_Q6, COHERE_NANO_Q5, COHERE_NANO_Q4,
    )
    private val byId = models.associateBy { it.id }
    fun find(id: String?): ModelDefinition = byId[id] ?: DEFAULT

    /** Strict lookup: null for an id that is not a native catalog entry. */
    fun findOrNull(id: String): ModelDefinition? = byId[id]
}

/**
 * Groups the native speech entries into the families a user thinks in.
 *
 * The repository publishes one GGUF per quantization, but the choice is "which
 * Ultra / which Redux / which Cohere", so each family is one card listing its
 * variants. Single models (Parakeet v3, Redux TQ1, Whistle) stay individual
 * rows in the general list. Both Settings and onboarding derive from
 * [ModelCatalog.models]; [settingsModels] is the complete Settings surface and
 * [settingsStandalone] is what the general picker still has to show.
 */
data class ModelFamily(
    val id: String,
    val title: String,
    val license: String,
    /** Ascending download size, so the first entry is the cheapest choice. */
    val models: List<ModelDefinition>
)

object ModelFamilies {
    val ULTRA = ModelFamily("parakeet-ultra", "Moondream Parakeet Ultra", ModelCatalog.PARAKEET_LICENSE,
        listOf(ModelCatalog.ULTRA_Q4, ModelCatalog.ULTRA_Q8))
    val REDUX = ModelFamily("parakeet-redux", "Moondream Parakeet Redux", ModelCatalog.PARAKEET_LICENSE,
        listOf(ModelCatalog.REDUX_Q2, ModelCatalog.REDUX_Q4, ModelCatalog.REDUX_Q8))
    val COHERE_2 = ModelFamily("cohere-transcribe-2", "Cohere Transcribe 2", ModelCatalog.COHERE_LICENSE,
        listOf(ModelCatalog.COHERE_2_Q4, ModelCatalog.COHERE_2_Q5, ModelCatalog.COHERE_2_Q6, ModelCatalog.COHERE_2_Q8))
    val COHERE_NANO = ModelFamily("cohere-transcribe-2-nano", "Cohere Transcribe 2 Nano", ModelCatalog.COHERE_LICENSE,
        listOf(ModelCatalog.COHERE_NANO_Q4, ModelCatalog.COHERE_NANO_Q5, ModelCatalog.COHERE_NANO_Q6, ModelCatalog.COHERE_NANO_Q8))

    val native: List<ModelFamily> = listOf(ULTRA, REDUX, COHERE_2, COHERE_NANO)

    /** Family cards rendered by Settings. */
    val settingsCards: List<ModelFamily> get() = native

    /** Ids already presented by a family card; the general list must not repeat them. */
    val cardIds: Set<String> = native.flatMap { family -> family.models.map { it.id } }.toSet()

    /** Native entries shown as individual rows instead of inside a family card. */
    fun settingsStandalone(models: List<ModelDefinition> = ModelCatalog.models): List<ModelDefinition> =
        models.filterNot { it.id in cardIds }

    /** Every native model reachable from Settings, in card-then-row order. */
    fun settingsModels(models: List<ModelDefinition> = ModelCatalog.models): List<ModelDefinition> =
        settingsCards.flatMap { it.models } + settingsStandalone(models)
}
