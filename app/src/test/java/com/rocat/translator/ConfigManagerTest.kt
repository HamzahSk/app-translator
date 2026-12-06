package com.rocat.translator

import android.content.Context
import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Test
import org.mockito.ArgumentMatchers.anyString
import org.mockito.Mockito
import java.io.File

class ConfigManagerTest {
    private fun config(values: MutableMap<String, String> = mutableMapOf()): ConfigManager {
        val prefs = Mockito.mock(SharedPreferences::class.java)
        val editor = Mockito.mock(SharedPreferences.Editor::class.java, Mockito.RETURNS_SELF)
        val context = Mockito.mock(Context::class.java)
        Mockito.`when`(context.getSharedPreferences("ScreenTranslatorPrefs", Context.MODE_PRIVATE)).thenReturn(prefs)
        Mockito.`when`(context.noBackupFilesDir).thenReturn(File(requireNotNull(System.getProperty("java.io.tmpdir"))))
        Mockito.`when`(prefs.edit()).thenReturn(editor)
        Mockito.`when`(prefs.contains(anyString())).thenAnswer { values.containsKey(it.getArgument<String>(0)) }
        Mockito.`when`(prefs.getString(anyString(), Mockito.nullable(String::class.java))).thenAnswer {
            values[it.getArgument<String>(0)] ?: it.getArgument<String?>(1)
        }
        Mockito.`when`(editor.putString(anyString(), anyString())).thenAnswer {
            values[it.getArgument<String>(0)] = it.getArgument(1)
            editor
        }
        Mockito.`when`(editor.remove(anyString())).thenAnswer {
            values.remove(it.getArgument<String>(0))
            editor
        }
        return ConfigManager(context)
    }

    @Test fun `capture workflow persists independently of translation engine and hidden settings`() {
        val values = mutableMapOf("translationMode" to "online", "bubbleTextColor" to "#123456", "customInstruction" to "Keep honorifics")
        val settings = config(values)
        assertEquals(CaptureMode.AUTOMATIC, settings.captureMode)
        settings.captureMode = CaptureMode.MANUAL
        assertEquals(CaptureMode.MANUAL, config(values).captureMode)
        assertEquals("online", settings.translationMode)
        assertEquals("#123456", settings.bubbleTextColor)
        assertEquals("Keep honorifics", settings.customInstruction)
        settings.captureMode = CaptureMode.AUTOMATIC
        assertEquals(CaptureMode.AUTOMATIC, config(values).captureMode)
    }

    @Test fun `fresh preferences select auto detect and retain an explicit choice`() {
        assertEquals("auto", config().sourceLanguage)
        assertEquals("ja", config(mutableMapOf("sourceLanguage" to "ja")).sourceLanguage)
    }

    @Test fun `legacy custom model migrates to selected provider and survives another config instance`() {
        val values = mutableMapOf("apiProvider" to "gemini", "apiModel" to "my-custom-model")
        assertEquals("my-custom-model", config(values).apiModel)
        assertEquals("my-custom-model", config(values).apiModel)
        assertEquals(false, values.containsKey("apiModel"))
    }

    @Test fun `provider defaults and saved custom names remain independent`() {
        val values = mutableMapOf<String, String>()
        val settings = config(values)
        assertEquals("gpt-4o-mini", settings.apiModel)
        settings.apiModel = "private-openai-model"
        settings.apiProvider = "gemini"
        assertEquals("gemini-2.5-flash", settings.apiModel)
        settings.apiModel = "private-gemini-model"
        settings.apiProvider = "openai"
        assertEquals("private-openai-model", settings.apiModel)
    }
}
