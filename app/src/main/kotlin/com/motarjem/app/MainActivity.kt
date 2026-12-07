package com.motarjem.app

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.*

class MainActivity : Activity() {
    private val captureRequest = 501
    private lateinit var status: TextView
    private lateinit var start: Button
    private lateinit var stop: Button
    private var receiverRegistered = false

    private val statusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioCaptureService.ACTION_STATUS) {
                val message = intent.getStringExtra(AudioCaptureService.EXTRA_STATUS) ?: return
                runOnUiThread { status.text = message }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences(FloatingTranslationWindow.PREFS, MODE_PRIVATE)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(22, 28, 22, 24)
            setBackgroundColor(0xFF101827.toInt())
        }
        fun label(value: String, size: Float, color: Int = 0xFFFFFFFF.toInt()) = TextView(this).apply {
            text = value; textSize = size; setTextColor(color); gravity = Gravity.CENTER
            setPadding(6, 10, 6, 10)
        }
        root.addView(label("مترجم", 30f))
        root.addView(label("ترجمة فورية من صوت الجهاز — بدون دبلجة صوتية", 15f, 0xFFB8C5D9.toInt()))
        status = label("جاهز", 14f, 0xFF69D6B0.toInt())
        root.addView(status)

        root.addView(label("ما الذي يظهر في النافذة؟", 17f))
        val mode = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf("الترجمة العربية فقط", "النص الأصلي فقط", "النص الأصلي والترجمة"))
            setSelection(prefs.getInt("mode", 0).coerceIn(0, 2))
            onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
                override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: android.view.View?, position: Int, id: Long) { prefs.edit().putInt("mode", position).apply() }
            }
        }
        root.addView(mode, LinearLayout.LayoutParams(-1, 52))

        addSetting(root, "شفافية الخلفية", 0, 100, prefs.getInt("alpha", 82)) { prefs.edit().putInt("alpha", it).apply() }
        addSetting(root, "حجم الخط", 12, 32, prefs.getInt("font", 20)) { prefs.edit().putInt("font", it).apply() }
        addSetting(root, "عدد الأسطر الظاهرة", 1, 6, prefs.getInt("lines", 2)) { prefs.edit().putInt("lines", it).apply() }
        addSetting(root, "عرض النافذة", 220, 420, prefs.getInt("width", 320)) { prefs.edit().putInt("width", it).apply() }

        root.addView(label("النافذة العائمة قابلة للسحب والتحريك. استخدم أزرار + و− داخلها لتغيير ارتفاعها.", 13f, 0xFFB8C5D9.toInt()))
        start = Button(this).apply { text = "ابدأ الترجمة"; setOnClickListener { preparePermissionsAndCapture() } }
        stop = Button(this).apply { text = "إيقاف الترجمة"; isEnabled = false; setOnClickListener { stopCapture() } }
        root.addView(start, LinearLayout.LayoutParams(-1, 54))
        root.addView(stop, LinearLayout.LayoutParams(-1, 54))
        root.addView(label("تنبيه: التقاط الصوت يعتمد على سماح التطبيق المصدر. قد تمنع بعض التطبيقات والمحتويات المحمية التقاط الصوت.", 12f, 0xFFFFC66D.toInt()))
        setContentView(ScrollView(this).apply { addView(root) })

        val filter = IntentFilter(AudioCaptureService.ACTION_STATUS)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(statusReceiver, filter, RECEIVER_NOT_EXPORTED) else registerReceiver(statusReceiver, filter)
        receiverRegistered = true
    }

    private fun addSetting(root: LinearLayout, title: String, min: Int, max: Int, initial: Int, save: (Int) -> Unit) {
        val heading = TextView(this).apply { text = "$title: $initial"; textSize = 15f; setTextColor(-1); setPadding(4, 8, 4, 0) }
        val seek = SeekBar(this).apply { this.max = max - min; progress = (initial - min).coerceIn(0, max - min) }
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar?, value: Int, fromUser: Boolean) { val v = value + min; heading.text = "$title: $v"; save(v) }
            override fun onStartTrackingTouch(bar: SeekBar?) {}
            override fun onStopTrackingTouch(bar: SeekBar?) {}
        })
        root.addView(heading); root.addView(seek)
    }

    private fun preparePermissionsAndCapture() {
        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this)) {
            status.text = "اسمح بظهور النافذة فوق التطبيقات ثم ارجع واضغط ابدأ"
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            return
        }
        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        startActivityForResult(manager.createScreenCaptureIntent(), captureRequest)
    }

    @Deprecated("Deprecated API retained for broad device compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != captureRequest) return
        if (resultCode != RESULT_OK || data == null) { status.text = "لم تسمح بالتقاط صوت الجهاز"; return }
        val serviceIntent = Intent(this, AudioCaptureService::class.java).apply {
            putExtra(AudioCaptureService.EXTRA_RESULT_CODE, resultCode)
            putExtra(AudioCaptureService.EXTRA_DATA, data)
        }
        try {
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(serviceIntent) else startService(serviceIntent)
            start.isEnabled = false; stop.isEnabled = true; status.text = "جارٍ تشغيل الترجمة"
        } catch (e: Exception) { status.text = "تعذر تشغيل الخدمة: ${e.message ?: "خطأ"}" }
    }

    private fun stopCapture() {
        stopService(Intent(this, AudioCaptureService::class.java))
        start.isEnabled = true; stop.isEnabled = false; status.text = "متوقف"
    }

    override fun onResume() {
        super.onResume()
        if (::start.isInitialized && Build.VERSION.SDK_INT >= 23 && Settings.canDrawOverlays(this)) status.text = "جاهز — اضغط ابدأ الترجمة"
    }

    override fun onDestroy() {
        if (receiverRegistered) try { unregisterReceiver(statusReceiver) } catch (_: Exception) {}
        super.onDestroy()
    }
}
