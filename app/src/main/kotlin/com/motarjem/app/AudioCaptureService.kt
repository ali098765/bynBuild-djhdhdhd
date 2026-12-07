package com.motarjem.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream
import kotlin.concurrent.thread
import kotlin.math.sqrt

class AudioCaptureService : Service() {
    private var projection: MediaProjection? = null
    private var recorder: AudioRecord? = null
    private var voskModel: Model? = null
    private var recognizer: Recognizer? = null
    private var translator: Translator? = null
    private var floating: FloatingTranslationWindow? = null
    @Volatile private var capturing = false
    @Volatile private var lastPartial = ""
    @Volatile private var lastPartialAt = 0L
    @Volatile private var translationSequence = 0
    private val main = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createNotificationChannel()
        val notification = Notification.Builder(this, CHANNEL_ID).setContentTitle("مترجم")
            .setContentText("يعرض ترجمة نصية مباشرة من صوت الجهاز").setSmallIcon(android.R.drawable.ic_menu_view).setOngoing(true).build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        else startForeground(NOTIFICATION_ID, notification)

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
        val data = if (Build.VERSION.SDK_INT >= 33) intent?.getParcelableExtra(EXTRA_DATA, Intent::class.java) else {
            @Suppress("DEPRECATION") intent?.getParcelableExtra(EXTRA_DATA)
        }
        if (resultCode == 0 || data == null) { sendStatus("بيانات إذن التقاط الصوت غير صالحة"); stopSelf(); return START_NOT_STICKY }
        try {
            floating = FloatingTranslationWindow(this)
            floating?.show()
            projection = (getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager).getMediaProjection(resultCode, data)
            prepareEnginesAndCapture()
        } catch (e: Exception) { sendStatus("تعذر بدء الترجمة: ${e.message ?: "خطأ"}"); stopSelf() }
        return START_NOT_STICKY
    }

    private fun prepareEnginesAndCapture() {
        thread(name = "SpeechEngineSetup") {
            try {
                sendStatus("تنزيل نموذج التعرف على الكلام لأول مرة")
                val modelDir = ensureEnglishModel()
                voskModel = Model(modelDir.absolutePath)
                recognizer = Recognizer(voskModel, 16000.0f)
                val options = TranslatorOptions.Builder().setSourceLanguage(TranslateLanguage.ENGLISH).setTargetLanguage(TranslateLanguage.ARABIC).build()
                translator = Translation.getClient(options)
                translator!!.downloadModelIfNeeded(DownloadConditions.Builder().build())
                    .addOnSuccessListener { sendStatus("جاهز — الترجمة النصية الإنجليزية إلى العربية تعمل"); beginCapture() }
                    .addOnFailureListener { e -> sendStatus("تعذر تنزيل نموذج الترجمة: ${e.localizedMessage}"); stopSelf() }
            } catch (e: Exception) {
                sendStatus("تعذر تجهيز محرك التعرف: ${e.localizedMessage ?: e.javaClass.simpleName}")
                stopSelf()
            }
        }
    }

    private fun ensureEnglishModel(): File {
        val base = File(filesDir, "vosk-model-small-en-us-0.15")
        if (File(base, "conf/model.conf").exists()) return base
        val zipFile = File(cacheDir, "vosk-en.zip")
        val url = URL("https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip")
        val connection = (url.openConnection() as HttpURLConnection).apply { connectTimeout = 20000; readTimeout = 120000 }
        connection.connect()
        if (connection.responseCode !in 200..299) throw IllegalStateException("تعذر تنزيل نموذج التعرف (${connection.responseCode})")
        connection.inputStream.use { input -> FileOutputStream(zipFile).use { output -> input.copyTo(output) } }
        ZipInputStream(BufferedInputStream(zipFile.inputStream())).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val out = File(filesDir, entry.name)
                if (!out.canonicalPath.startsWith(filesDir.canonicalPath + File.separator)) throw IllegalStateException("مسار ملف نموذج غير صالح")
                if (entry.isDirectory) out.mkdirs() else { out.parentFile?.mkdirs(); FileOutputStream(out).use { zis.copyTo(it) } }
                zis.closeEntry(); entry = zis.nextEntry
            }
        }
        zipFile.delete()
        if (!File(base, "conf/model.conf").exists()) throw IllegalStateException("نموذج التعرف غير مكتمل")
        return base
    }

    private fun beginCapture() {
        val mp = projection ?: return
        val rate = 16000
        val config = AudioPlaybackCaptureConfiguration.Builder(mp)
            .addMatchingUsage(android.media.AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(android.media.AudioAttributes.USAGE_GAME)
            .addMatchingUsage(android.media.AudioAttributes.USAGE_UNKNOWN).build()
        val format = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_IN_MONO).build()
        val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (min <= 0) throw IllegalStateException("صيغة التقاط الصوت غير مدعومة")
        val size = min.coerceAtLeast(4096) * 2
        val audio = AudioRecord.Builder().setAudioFormat(format).setBufferSizeInBytes(size).setAudioPlaybackCaptureConfig(config).build()
        if (audio.state != AudioRecord.STATE_INITIALIZED) { audio.release(); throw IllegalStateException("فشل تهيئة التقاط صوت الجهاز") }
        recorder = audio; capturing = true; audio.startRecording()
        sendStatus("يستمع الآن — يعرض الكلام والترجمة تباعاً")
        thread(name = "SystemAudioSpeechRecognition") {
            val shorts = ShortArray(size / 2)
            val bytes = ByteArray(shorts.size * 2)
            while (capturing) {
                val count = try { audio.read(shorts, 0, shorts.size) } catch (_: Exception) { -1 }
                if (count > 0) {
                    var sum = 0.0
                    for (i in 0 until count) { val v = shorts[i].toDouble(); sum += v * v; val s = shorts[i].toInt(); bytes[i * 2] = (s and 0xff).toByte(); bytes[i * 2 + 1] = ((s shr 8) and 0xff).toByte() }
                    val rms = sqrt(sum / count).toInt()
                    val r = recognizer ?: continue
                    try {
                        if (r.acceptWaveForm(bytes, count * 2)) {
                            val finalText = JSONObject(r.result).optString("text").trim()
                            if (finalText.isNotBlank()) translateAndRender(finalText, true)
                            lastPartial = ""
                        } else {
                            val partial = JSONObject(r.partialResult).optString("partial").trim()
                            val now = System.currentTimeMillis()
                            if (rms > 45 && partial.isNotBlank() && partial != lastPartial && now - lastPartialAt >= 350) {
                                lastPartial = partial; lastPartialAt = now
                                translateAndRender(partial, false)
                            }
                        }
                    } catch (e: Exception) { sendStatus("خطأ في التعرف على الكلام: ${e.localizedMessage}") }
                } else if (count < 0) { sendStatus("توقف التقاط الصوت (رمز $count)"); break }
            }
        }
    }

    private fun translateAndRender(source: String, finalized: Boolean) {
        val tr = translator ?: return
        val sequence = ++translationSequence
        main.post { floating?.render(source, "", finalized = false) }
        tr.translate(source).addOnSuccessListener { translated ->
            if (sequence != translationSequence || translated.isBlank()) return@addOnSuccessListener
            main.post {
                floating?.render(source, translated, finalized)
                sendBroadcast(Intent(ACTION_TRANSLATION).setPackage(packageName)
                    .putExtra(EXTRA_ORIGINAL, source).putExtra(EXTRA_TRANSLATED, translated).putExtra(EXTRA_FINAL, finalized))
            }
            sendStatus("الترجمة النصية تعمل")
        }.addOnFailureListener { e -> sendStatus("تعذرت الترجمة: ${e.localizedMessage}") }
    }

    private fun sendStatus(message: String) { sendBroadcast(Intent(ACTION_STATUS).setPackage(packageName).putExtra(EXTRA_STATUS, message)) }
    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(CHANNEL_ID, "الترجمة المباشرة", NotificationManager.IMPORTANCE_LOW))
    }

    override fun onDestroy() {
        capturing = false
        try { recorder?.stop() } catch (_: Exception) {}
        recorder?.release(); recorder = null
        try { projection?.stop() } catch (_: Exception) {}
        projection = null
        try { recognizer?.close() } catch (_: Exception) {}
        try { voskModel?.close() } catch (_: Exception) {}
        translator?.close(); translator = null
        main.post { floating?.hide(); floating = null }
        super.onDestroy()
    }

    companion object {
        const val ACTION_STATUS = "com.motarjem.app.CAPTURE_STATUS"
        const val ACTION_TRANSLATION = "com.motarjem.app.TRANSLATION"
        const val EXTRA_STATUS = "status"
        const val EXTRA_ORIGINAL = "original"
        const val EXTRA_TRANSLATED = "translated"
        const val EXTRA_FINAL = "finalized"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_DATA = "result_data"
        private const val CHANNEL_ID = "audio_capture"
        private const val NOTIFICATION_ID = 72
    }
}
