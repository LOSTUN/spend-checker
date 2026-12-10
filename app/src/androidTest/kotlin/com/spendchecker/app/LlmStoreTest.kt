package com.spendchecker.app

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.spendchecker.app.ml.LlmStore
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Adding the AI model: only the expected files, only with the pinned hashes. Wrong files are rejected with a
 * message and leave nothing behind. The real model is imported too when it was copied in (see LlmOnDeviceTest):
 *   adb push models/llm/spendchecker-llm-qwen3-0.6b.zip /data/local/tmp/
 *   adb shell run-as com.spendchecker cp /data/local/tmp/spendchecker-llm-qwen3-0.6b.zip cache/
 */
@RunWith(AndroidJUnit4::class)
class LlmStoreTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val store = LlmStore(context)

    @Before @After fun clean() = runBlocking { store.remove() }

    private fun zip(vararg files: Pair<String, String>): Uri {
        val f = File(context.cacheDir, "test-model.zip")
        ZipOutputStream(f.outputStream()).use { z -> files.forEach { (n, body) -> z.putNextEntry(ZipEntry(n)); z.write(body.toByteArray()); z.closeEntry() } }
        return Uri.fromFile(f)
    }

    private val manifest = "manifest.json" to """{"id":"qwen3-0.6b-int8"}"""

    @Test
    fun startsWithNoModel() {
        assertThat(store.status.value).isEqualTo(LlmStore.Status.None)
        assertThat(store.installed()).isNull()
    }

    @Test
    fun rejectsAZipWithOtherFiles() = runBlocking {
        store.import(zip(manifest, "../evil.sh" to "x"))
        assertThat((store.status.value as LlmStore.Status.Failed).message).contains("isn't the Spend Checker AI model")
        assertThat(File(context.filesDir, "llm/current").exists()).isFalse()
    }

    @Test
    fun rejectsChangedFiles() = runBlocking {
        store.import(zip(manifest, "model.onnx" to "not a model", "tokenizer.json" to "{}", "config.json" to "{}"))
        assertThat((store.status.value as LlmStore.Status.Failed).message).contains("doesn't match")
        assertThat(store.installed()).isNull()
    }

    @Test
    fun rejectsAnIncompleteZip() = runBlocking {
        store.import(zip(manifest, "config.json" to "{}"))
        assertThat((store.status.value as LlmStore.Status.Failed).message).contains("incomplete")
    }

    @Test
    fun importsTheRealModelAndRemovesIt() = runBlocking {
        val real = File(context.cacheDir, "spendchecker-llm-qwen3-0.6b.zip")
        assumeTrue("copy the real zip in first (see class doc)", real.exists())
        store.import(Uri.fromFile(real))
        assertThat(store.status.value).isInstanceOf(LlmStore.Status.Ready::class.java)
        assertThat(store.installed()!!.id).isEqualTo("qwen3-0.6b-int8")
        store.remove()
        assertThat(store.installed()).isNull()
        assertThat(File(context.filesDir, "llm").exists()).isFalse()
    }
}
