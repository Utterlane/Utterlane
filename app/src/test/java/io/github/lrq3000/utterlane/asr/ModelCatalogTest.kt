package io.github.lrq3000.utterlane.asr

import org.junit.Assert.*
import org.junit.Test

class ModelCatalogTest {
    @Test fun defaultAndUnknownSelectionUseUltraQ8() {
        assertEquals("parakeet-ultra-q8_0", ModelCatalog.DEFAULT.id)
        assertSame(ModelCatalog.ULTRA_Q8, ModelCatalog.DEFAULT)
        assertEquals(ModelBackend.CRISP, ModelCatalog.DEFAULT.backend)
        assertEquals(ModelCatalog.DEFAULT, ModelCatalog.find(null))
        assertEquals(ModelCatalog.DEFAULT, ModelCatalog.find("unknown"))
        assertEquals(16, ModelCatalog.models.size)
    }
    @Test fun explicitSelectionsStillResolveToTheirOwnModels() {
        for (model in ModelCatalog.models) {
            assertSame(model, ModelCatalog.find(model.id))
        }
        assertEquals(ModelCatalog.models.size, ModelCatalog.models.map { it.id }.toSet().size)
        assertEquals(ModelBackend.SHERPA, ModelCatalog.find("parakeet-v3").backend)
    }
    @Test fun storagePathsStayStableWhenTheDefaultChanges() {
        assertEquals("parakeet-v3", ModelCatalog.find("parakeet-v3").relativeDirectory)
        assertEquals("models/parakeet-ultra-q8_0", ModelCatalog.find("parakeet-ultra-q8_0").relativeDirectory)
        for (model in ModelCatalog.models.filter { it.backend == ModelBackend.CRISP }) {
            assertEquals("models/${model.id}", model.relativeDirectory)
        }
    }
    @Test fun alternativesHavePinnedArtifactsAndTruthfulSizes() {
        val alternatives = ModelCatalog.models.filter {
            it.backend == ModelBackend.CRISP && it.id.startsWith("parakeet-") && it.id != "parakeet-redux-q2_0"
        }
        assertEquals(4, alternatives.size)
        for (model in alternatives) {
            assertEquals(1, model.artifacts.size)
            val artifact = model.artifacts.single()
            assertTrue(artifact.sha256!!.matches(Regex("[a-f0-9]{64}")))
            assertTrue(artifact.url.startsWith("https://huggingface.co/cstr/"))
            assertTrue(artifact.bytes == 402226496L || artifact.bytes == 674342400L)
            assertEquals("model.gguf", artifact.localName)
        }
    }
    @Test fun compactReduxHasSeparateIdentityBackendAndPinnedSmallArtifact() {
        val compact = ModelCatalog.find("parakeet-redux-tq1-q8-native")
        assertEquals("parakeet-redux-tq1-q8-native", compact.id)
        assertEquals(ModelBackend.TRANSCRIBE_CPP, compact.backend)
        assertEquals("models/${compact.id}", compact.relativeDirectory)
        val file = compact.artifacts.single()
        assertEquals(159121504L, file.bytes)
        assertEquals("74f43ba852479e86e29df92cdbc89aa8215c7e8070f711be424ff466415b6184", file.sha256)
        assertTrue(file.url.contains("/87cbc354ce32bc9fe144b5b7bcdd9c68538907a9/"))
        assertTrue(file.url.endsWith("parakeet-redux-0.6b-TQ1_Q8_0.gguf"))
        assertEquals(13, ModelCatalog.models.count { it.backend == ModelBackend.CRISP })
        assertEquals(ModelBackend.SHERPA, ModelCatalog.PARAKEET_V3.backend)
    }
    @Test fun reduxQ2HasAnIndependentVerifiedDownloadIdentity() {
        val q2 = ModelCatalog.find("parakeet-redux-q2_0")
        val tq1 = ModelCatalog.find("parakeet-redux-tq1-q8-native")
        assertSame(ModelCatalog.REDUX_Q2, q2)
        assertEquals(ModelBackend.CRISP, q2.backend)
        assertEquals("models/parakeet-redux-q2_0", q2.relativeDirectory)
        assertNotEquals(tq1.relativeDirectory, q2.relativeDirectory)
        val file = q2.artifacts.single()
        assertEquals("model.gguf", file.localName)
        assertEquals(217248256L, q2.downloadBytes)
        assertEquals("227c2a59d5bb7f543edfe40fda44b380c8e7100f2409468029be99fc9b0caaf9", file.sha256)
        assertEquals("https://huggingface.co/cstr/parakeet-redux-GGUF/resolve/da543757/parakeet-redux-q2_0.gguf", file.url)
    }
    @Test fun cohereTranscribe2AndNanoExposeAllFourPinnedQuantizations() {
        data class Expected(val id: String, val base: String, val file: String, val bytes: Long, val sha256: String)
        val twoB = "https://huggingface.co/cstr/cohere-transcribe-2.0-GGUF/resolve/22225efed010d41d55c7b6e188111088fab07be4"
        val nano = "https://huggingface.co/cstr/cohere-transcribe-2.0-nano-GGUF/resolve/e6ea048e799a67d0d41085ccb48d72f34a6aaecb"
        val expected = listOf(
            Expected("cohere-transcribe-2-q8_0", twoB, "cohere-transcribe-2-q8_0.gguf", 2313732064L, "4f9e7fa9b5af1f4f993d6984f2218ffa38502a8578dc821f99aecefbea561820"),
            Expected("cohere-transcribe-2-q6_k", twoB, "cohere-transcribe-2-q6_k.gguf", 1799415776L, "ec82474c15aaa0b071b58fdb94fb989224fd4d44b1916dbcd0038b8d11a35fc9"),
            Expected("cohere-transcribe-2-q5_k", twoB, "cohere-transcribe-2-q5_k.gguf", 1517371360L, "f13ebce25f139a2cff7055b185a54238bc63f47f849ca41cedc5592a9761bb41"),
            Expected("cohere-transcribe-2-q4_k", twoB, "cohere-transcribe-2-q4_k.gguf", 1251917792L, "1d20179c4e6a1025b88be8b688e0fd3889064d81e78ba035c5dc9d1e1a722960"),
            Expected("cohere-transcribe-2-nano-q8_0", nano, "cohere-transcribe-2-nano-q8_0.gguf", 504498240L, "190d17c4cc5eb57cea55d4b8dae41ec1c033c6f7e8a7bd1efcd526d0cc4e9037"),
            Expected("cohere-transcribe-2-nano-q6_k", nano, "cohere-transcribe-2-nano-q6_k.gguf", 397520960L, "77919e89a45e898e34c73c91a2cecf1d7376ff7aed42422776596a3b3753a968"),
            Expected("cohere-transcribe-2-nano-q5_k", nano, "cohere-transcribe-2-nano-q5_k.gguf", 338856000L, "3382370e11f8bc6bf69e98873af20fc8fdb04f30bdc57521640f740405f5acbe"),
            Expected("cohere-transcribe-2-nano-q4_k", nano, "cohere-transcribe-2-nano-q4_k.gguf", 283641920L, "8371a9b6f043166d2775094de78bf070f949959abb5739be247c5300b8deb3b6"),
        )
        assertEquals(8, ModelCatalog.models.count { it.crispSessionBackend == ModelCatalog.COHERE_V2_BACKEND })
        for (item in expected) {
            val model = requireNotNull(ModelCatalog.findOrNull(item.id)) { "Missing ${item.id}" }
            assertEquals(ModelBackend.CRISP, model.backend)
            assertEquals(ModelCatalog.COHERE_V2_BACKEND, model.crispSessionBackend)
            assertTrue(model.crispUsesSession)
            assertTrue(model.usesOwnedAudio)
            assertTrue(model.supportsAutomaticSpeakerAlignment)
            assertEquals("models/${item.id}", model.relativeDirectory)
            assertEquals(ModelCatalog.COHERE_LICENSE, model.license)
            assertEquals(item.bytes, model.downloadBytes)
            assertTrue(item.sha256.matches(Regex("[a-f0-9]{64}")))
            val artifact = model.artifacts.single()
            assertEquals("model.gguf", artifact.localName)
            assertEquals(item.bytes, artifact.bytes)
            assertEquals(item.sha256, artifact.sha256)
            assertEquals("${item.base}/${item.file}", artifact.url)
            assertEquals(item.file, model.remoteFileName)
            assertTrue(model.explanation in setOf(ModelExplanation.COHERE, ModelExplanation.COHERE_NANO))
            assertNull(model.tier)
        }
    }
    @Test fun onlyCohereAndCustomModelsUseTheGenericCrispSessionBackend() {
        for (model in ModelCatalog.models.filter { it.backend == ModelBackend.CRISP }) {
            if (model.id.startsWith("cohere-transcribe-2")) {
                assertTrue(model.id, model.crispUsesSession)
                assertEquals(ModelCatalog.COHERE_V2_BACKEND, model.crispSessionBackend)
            } else {
                assertFalse(model.id, model.crispUsesSession)
                assertNull(model.crispSessionBackend)
            }
        }
        val custom = ModelDefinition("custom-session-fixture", "Custom fixture", ModelBackend.CRISP,
            listOf(ModelArtifact("https://example.invalid/model.gguf", "model.gguf", 1, null)))
        assertTrue(custom.crispUsesSession)
        assertNull(custom.crispSessionBackend)
    }
    @Test fun settingsFamiliesAndStandaloneRowsCoverEveryCatalogEntry() {
        val listed = ModelFamilies.settingsModels()
        assertEquals(ModelCatalog.models.map { it.id }.toSet(), listed.map { it.id }.toSet())
        assertEquals(ModelCatalog.models.size, listed.size)
        assertEquals(4, ModelFamilies.COHERE_2.models.size)
        assertEquals(4, ModelFamilies.COHERE_NANO.models.size)
        assertEquals(ModelCatalog.models.size, ModelFamilies.cardIds.size + ModelFamilies.settingsStandalone().size)
    }
    @Test fun artifactVerifierRejectsTruncatedAndWrongContent() {
        val directory = java.nio.file.Files.createTempDirectory("model-integrity").toFile()
        try {
            val file = java.io.File(directory, "model")
            file.writeText("abc")
            val good = ModelArtifact("https://example.invalid/model", "model", 3,
                "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")
            assertTrue(ArtifactVerifier.valid(file, good))
            assertFalse(ArtifactVerifier.valid(file, good.copy(bytes = 4)))
            assertFalse(ArtifactVerifier.valid(file, good.copy(sha256 = "0".repeat(64))))
        } finally { directory.deleteRecursively() }
    }

    @Test fun whistleRoutesOnlyThroughItsPinnedNativeModelAndRejectsSameSizeWrongData() {
        val whistle = requireNotNull(ModelCatalog.findOrNull("whistle")) { "No opt-in Whistle model is registered" }
        assertEquals("WHISTLE", whistle.backend.name)
        assertTrue(whistle.usesOwnedAudio)
        assertFalse(whistle.supportsAutomaticSpeakerAlignment)
        assertEquals("models/whistle", whistle.relativeDirectory)
        assertEquals("whistle.cact", whistle.primaryFile)
        assertSame(ModelCatalog.ULTRA_Q8, ModelCatalog.find(null))
        val artifact = whistle.artifacts.single()
        assertEquals(16919407L, artifact.bytes)
        assertEquals("b6e02f048568ac5d01a2042556c658061e699acbc0aa2a1439f52f3d461dffeb", artifact.sha256)
        assertTrue(artifact.url.endsWith("/88cb00eeb8928ddbcd410b491584f938ba030b07/whistle.cact"))
        val file = java.nio.file.Files.createTempFile("whistle-wrong-content", ".cact").toFile()
        try {
            java.io.RandomAccessFile(file, "rw").use { it.setLength(16919407L) }
            assertFalse(ArtifactVerifier.valid(file, artifact))
        } finally { file.delete() }
    }
}
