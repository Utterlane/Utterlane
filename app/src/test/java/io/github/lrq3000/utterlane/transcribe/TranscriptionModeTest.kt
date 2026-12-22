package io.github.lrq3000.utterlane.transcribe

import io.github.lrq3000.utterlane.asr.ModelCatalog
import io.github.lrq3000.utterlane.asr.RecognitionMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TranscriptionModeTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun queueJournalPersistsPreciseModeAndReadsLegacyRecordsAsStandard() {
        val journal = QueueJournal(temp.root)
        val standard = journal.add("standard-audio", "Standard", false)
        val precise = journal.add("precise-audio", "Precise", false, mode = RecognitionMode.PRECISE)
        val reopened = QueueJournal(temp.root)
        assertEquals(RecognitionMode.STANDARD, reopened.find(standard.id)?.mode)
        assertEquals(RecognitionMode.PRECISE, reopened.find(precise.id)?.mode)
        assertEquals(RecognitionMode.PRECISE, reopened.records().single { it.id == precise.id }.mode)
    }

    @Test fun legacyDescriptorWithoutModeDefaultsToStandard() {
        val journal = QueueJournal(temp.root)
        val row = journal.add("legacy-audio", "Legacy", false)
        val descriptor = java.io.File(temp.root, "${row.id}.job")
        val properties = io.github.lrq3000.utterlane.archive.ArchiveDisk.read(descriptor)
        properties.remove("mode")
        io.github.lrq3000.utterlane.archive.AudioMetadata.write(descriptor, properties)
        assertEquals(RecognitionMode.STANDARD, QueueJournal(temp.root).find(row.id)?.mode)
    }

    @Test fun onlyDirectCrispParakeetModelsOfferPrecise() {
        assertTrue(ModelCatalog.ULTRA_Q8.supportsPrecise)
        assertTrue(ModelCatalog.ULTRA_Q4.supportsPrecise)
        assertTrue(ModelCatalog.REDUX_Q8.supportsPrecise)
        assertTrue(ModelCatalog.REDUX_Q4.supportsPrecise)
        assertTrue(ModelCatalog.REDUX_Q2.supportsPrecise)
        assertFalse(ModelCatalog.PARAKEET_V3.supportsPrecise)
        assertFalse(ModelCatalog.WHISTLE.supportsPrecise)
        assertFalse(ModelCatalog.COHERE_2_Q8.supportsPrecise)
        assertFalse(ModelCatalog.REDUX_TERNARY.supportsPrecise)
    }

    @Test fun continuedPreciseRecordKeepsItsMode() {
        val journal = QueueJournal(temp.root)
        val row = journal.add("audio", "Precise", false, QueueStage.PAUSED, mode = RecognitionMode.PRECISE)
            .copy(resumeSamples = 32000, checkpointed = true)
        assertEquals(RecognitionMode.PRECISE, row.continued().mode)
    }
}
