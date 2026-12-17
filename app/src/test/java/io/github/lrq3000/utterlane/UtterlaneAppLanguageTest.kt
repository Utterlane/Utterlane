package io.github.lrq3000.utterlane

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.content.res.Configuration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowProcess

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28])
class UtterlaneAppLanguageTest {
    private val base = RuntimeEnvironment.getApplication().baseContext

    @Test fun isolatedWorkerNeverReadsPreferencesOnAttachOrConfigurationChange() {
        ShadowProcess.setIsolatedUid()
        val isolated = object : ContextWrapper(base) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                throw AssertionError("Isolated worker cannot read $name")
        }
        val worker = UtterlaneApp()
        shadowOf(worker).callAttach(isolated)
        worker.onConfigurationChanged(Configuration(base.resources.configuration))
        assertSame(isolated, worker.baseContext)
    }

    @Test fun mainProcessAppliesSavedLanguageAtStartupAndRefresh() {
        val language = base.getSharedPreferences("app-language", Context.MODE_PRIVATE)
        language.edit().putString("locale", "fr").apply()
        val app = UtterlaneApp()
        shadowOf(app).callAttach(base)
        assertEquals("fr", app.resources.configuration.locales[0].language)

        language.edit().putString("locale", "de").apply()
        app.onConfigurationChanged(Configuration(base.resources.configuration))
        assertEquals("de", app.resources.configuration.locales[0].language)
    }
}
