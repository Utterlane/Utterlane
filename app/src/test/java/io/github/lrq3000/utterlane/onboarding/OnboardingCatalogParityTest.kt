package io.github.lrq3000.utterlane.onboarding

import io.github.lrq3000.utterlane.asr.ModelArtifact
import io.github.lrq3000.utterlane.asr.ModelBackend
import io.github.lrq3000.utterlane.asr.ModelCatalog
import io.github.lrq3000.utterlane.asr.ModelDefinition
import io.github.lrq3000.utterlane.asr.ModelExplanation
import io.github.lrq3000.utterlane.asr.ModelFamilies
import io.github.lrq3000.utterlane.asr.ModelTier
import org.junit.Assert.*
import org.junit.Test

/** Settings and onboarding must derive from one catalog, never two drift-prone lists. */
class OnboardingCatalogParityTest {
    @Test fun onboardingAndSettingsExposeTheSameNativeCatalog() {
        val onboarding = onboardingModelsFromCatalog()
        val settings = ModelFamilies.settingsModels()
        val catalogIds = ModelCatalog.models.map { it.id }
        assertEquals(catalogIds.toSet(), onboarding.map { it.id }.toSet())
        assertEquals(onboarding.map { it.id }.toSet(), settings.map { it.id }.toSet())
        assertEquals(catalogIds.size, onboarding.size)
        assertEquals(catalogIds.size, settings.size)
    }

    @Test fun allEightCohereVariantsReachBothSurfaces() {
        val expected = setOf(
            "cohere-transcribe-2-q8_0", "cohere-transcribe-2-q6_k", "cohere-transcribe-2-q5_k", "cohere-transcribe-2-q4_k",
            "cohere-transcribe-2-nano-q8_0", "cohere-transcribe-2-nano-q6_k",
            "cohere-transcribe-2-nano-q5_k", "cohere-transcribe-2-nano-q4_k",
        )
        val cohereIds = ModelCatalog.models.filter { it.crispSessionBackend == ModelCatalog.COHERE_V2_BACKEND }.map { it.id }.toSet()
        assertEquals(expected, cohereIds)
        assertEquals(expected, ModelFamilies.COHERE_2.models.map { it.id }.toSet() +
            ModelFamilies.COHERE_NANO.models.map { it.id }.toSet())
        assertEquals(4, ModelFamilies.COHERE_2.models.size)
        assertEquals(4, ModelFamilies.COHERE_NANO.models.size)
        val onboardingIds = onboardingModelsFromCatalog().map { it.id }.toSet()
        val settingsIds = ModelFamilies.settingsModels().map { it.id }.toSet()
        assertTrue("Missing from onboarding: ${expected - onboardingIds}", onboardingIds.containsAll(expected))
        assertTrue("Missing from Settings: ${expected - settingsIds}", settingsIds.containsAll(expected))
    }

    @Test fun addingACatalogEntryFlowsToOnboardingAndSettings() {
        val extra = ModelDefinition(
            "synthetic-new-model", "Synthetic model · Q4_K", ModelBackend.CRISP,
            listOf(ModelArtifact("https://example.invalid/synthetic.gguf", "model.gguf", 123L, "0".repeat(64))),
            license = "Apache-2.0"
        )
        val catalog = ModelCatalog.models + extra
        val onboarding = onboardingModelsFromCatalog(catalog)
        val settings = ModelFamilies.settingsModels(catalog)
        val onboardingEntry = onboarding.single { it.id == extra.id }
        assertEquals("Synthetic model · Q4_K", onboardingEntry.name)
        assertEquals(123L, onboardingEntry.bytes)
        assertEquals(ModelExplanation.CURRENT, onboardingEntry.explanation)
        assertNull(onboardingEntry.tier)
        assertTrue(settings.any { it.id == extra.id })
        assertEquals(catalog.map { it.id }.toSet(), onboarding.map { it.id }.toSet())
        assertEquals(catalog.map { it.id }.toSet(), settings.map { it.id }.toSet())
    }

    @Test fun ramRecommendationsStayOnTheExistingSafeDefaults() {
        assertEquals(ModelTier.COMPACT, ModelCatalog.REDUX_Q2.tier)
        assertEquals(ModelTier.BALANCED, ModelCatalog.ULTRA_Q4.tier)
        assertEquals(ModelTier.FULL, ModelCatalog.ULTRA_Q8.tier)
        assertTrue(ModelCatalog.models.filter { it.id.startsWith("cohere-transcribe-2") }.all { it.tier == null })
        assertEquals("parakeet-redux-q2_0", ModelCatalog.models.first { it.tier == ModelTier.COMPACT }.id)
        assertEquals("parakeet-ultra-q4_k", ModelCatalog.models.first { it.tier == ModelTier.BALANCED }.id)
        assertEquals("parakeet-ultra-q8_0", ModelCatalog.models.first { it.tier == ModelTier.FULL }.id)
    }
}
