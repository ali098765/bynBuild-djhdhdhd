package com.motarjem.app

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.*
import kotlin.math.roundToInt

@Suppress("DEPRECATION")
class FloatingTranslationWindow(private val context: Context) {
    private val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val params = WindowManager.LayoutParams(
        prefs.getInt("width", 330), prefs.getInt("height", 190),
        if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else WindowManager.LayoutParams.TYPE_PHONE,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT
    ).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = prefs.getInt("y", 180) }

    private val outer = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(3, 3, 3, 3) }
    private val panel = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(12, 8, 12, 8) }
    private val header = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private val title = TextView(context).apply { text = "مترجم"; setTextColor(Color.WHITE); textSize = 14f; gravity = Gravity.CENTER_VERTICAL; setPadding(8, 5, 8, 5) }
    private val text = TextView(context).apply { setTextColor(prefs.getInt("textColor", Color.WHITE)); textSize = prefs.getInt("font", 22).toFloat(); gravity = Gravity.CENTER; textDirection = View.TEXT_DIRECTION_FIRST_STRONG_RTL; setPadding(8, 8, 8, 8) }
    private val footer = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private val resizeHandle = TextView(context).apply { text = "◢"; textSize = 20f; setTextColor(0xFFB8C8FF.toInt()); gravity = Gravity.RIGHT or Gravity.CENTER_VERTICAL; setPadding(8, 0, 8, 0) }
    private var visible = false
    private var collapsed = false
    private var blocks = mutableListOf<String>()
    private var dragRawX = 0f; private var dragRawY = 0f; private var originX = 0; private var originY = 0
    private var resizeRawX = 0f; private var resizeRawY = 0f; private var originW = 0; private var originH = 0

    init {
        outer.background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
            intArrayOf(0xFF05BFFF.toInt(), 0xFF5736FF.toInt(), 0xFFD34BFF.toInt())).apply { cornerRadius = 26f }
        panel.background = GradientDrawable().apply {
            setColor(prefs.getInt("backgroundColor", 0xE8101738.toInt()))
            cornerRadius = 23f
            setStroke(1, 0xAA8A8CFF.toInt())
        }
        val settings = makeButton("⚙") { showSettings() }
        val shrink = makeButton("−") { resizeBy(-35, -25) }
        val enlarge = makeButton("＋") { resizeBy(35, 25) }
        val close = makeButton("×") { hide() }
        header.addView(title, LinearLayout.LayoutParams(0, 42, 1f))
        header.addView(shrink); header.addView(enlarge); header.addView(settings); header.addView(close)
        footer.addView(TextView(context).apply { text = "اسحب الشريط لتحريك النافذة"; textSize = 10f; setTextColor(0xFFB8C8E8.toInt()) }, LinearLayout.LayoutParams(0, 30, 1f))
        footer.addView(resizeHandle, LinearLayout.LayoutParams(42, 30))
        panel.addView(header)
        panel.addView(View(context).apply { setBackgroundColor(0x668DAAFF) }, LinearLayout.LayoutParams(-1, 1))
        panel.addView(text, LinearLayout.LayoutParams(-1, 0, 1f))
        panel.addView(footer)
        outer.addView(panel, LinearLayout.LayoutParams(-1, -1))
        header.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { dragRawX=e.rawX; dragRawY=e.rawY; originX=params.x; originY=params.y; true }
                MotionEvent.ACTION_MOVE -> { params.x=originX+(e.rawX-dragRawX).roundToInt(); params.y=originY+(e.rawY-dragRawY).roundToInt(); prefs.edit().putInt("y",params.y).apply(); update(); true }
                else -> true
            }
        }
        resizeHandle.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { resizeRawX=e.rawX; resizeRawY=e.rawY; originW=params.width; originH=params.height; true }
                MotionEvent.ACTION_MOVE -> {
                    params.width=(originW+(e.rawX-resizeRawX).roundToInt()).coerceIn(220, 700)
                    params.height=(originH+(e.rawY-resizeRawY).roundToInt()).coerceIn(110, 700)
                    saveSize(); update(); true
                }
                else -> true
            }
        }
        applyPreferences()
    }

    private fun makeButton(label: String, action: () -> Unit) = TextView(context).apply {
        text=label; textSize=20f; gravity=Gravity.CENTER; setTextColor(Color.WHITE); setPadding(9, 2, 9, 2)
        setOnClickListener { action() }
    }
    private fun update() { if (visible) try { wm.updateViewLayout(outer, params) } catch (_: Exception) {} }
    private fun saveSize() { prefs.edit().putInt("width",params.width).putInt("height",params.height).apply() }
    private fun resizeBy(dw:Int, dh:Int) { params.width=(params.width+dw).coerceIn(220,700); params.height=(params.height+dh).coerceIn(110,700); saveSize(); update() }
    fun show() { if (visible) return; try { applyPreferences(); wm.addView(outer,params); visible=true } catch (_: Exception) {} }
    fun hide() { if (!visible) return; try { wm.removeView(outer) } catch (_: Exception) {}; visible=false }

    fun applyPreferences() {
        val alpha=prefs.getInt("alpha",88).coerceIn(0,100)/100f
        val bg=prefs.getInt("backgroundColor",0xE8101738.toInt())
        panel.background=GradientDrawable().apply { setColor(Color.argb((Color.alpha(bg)*alpha).roundToInt(),Color.red(bg),Color.green(bg),Color.blue(bg))); cornerRadius=23f; setStroke(1,0xAA8A8CFF.toInt()) }
        text.setTextColor(prefs.getInt("textColor",Color.WHITE))
        text.textSize=prefs.getInt("font",22).toFloat()
        params.width=prefs.getInt("width",330).coerceIn(220,700)
        params.height=prefs.getInt("height",190).coerceIn(110,700)
        update()
    }

    private fun showSettings() {
        val content=LinearLayout(context).apply { orientation=LinearLayout.VERTICAL; setPadding(22,8,22,8) }
        fun seek(label:String,key:String,min:Int,max:Int,default:Int,suffix:String="",onValue:((Int)->Unit)?=null) {
            val value=prefs.getInt(key,default).coerceIn(min,max)
            val heading=TextView(context).apply { text="$label: $value$suffix"; textSize=14f; setTextColor(Color.WHITE); setPadding(0,12,0,2) }
            val bar=SeekBar(context).apply { this.max=max-min; progress=value-min }
            bar.setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s:SeekBar?,p:Int,from:Boolean) { val v=p+min; heading.text="$label: $v$suffix"; prefs.edit().putInt(key,v).apply(); onValue?.invoke(v); applyPreferences() }
                override fun onStartTrackingTouch(s:SeekBar?) {}
                override fun onStopTrackingTouch(s:SeekBar?) {}
            })
            content.addView(heading); content.addView(bar)
        }
        seek("حجم الخط","font",12,42,22," px")
        seek("عدد الأسطر","lines",1,6,2)
        seek("الشفافية","alpha",10,100,88,"%")
        seek("عرض النافذة","width",220,700,330," px")
        seek("ارتفاع النافذة","height",110,700,190," px")
        val colorLabel=TextView(context).apply { text="لون النص"; setTextColor(Color.WHITE); textSize=14f; setPadding(0,12,0,4) }; content.addView(colorLabel)
        val colors=listOf(Color.WHITE,0xFFFFEB3B.toInt(),0xFF00E5FF.toInt(),0xFFFF80AB.toInt(),0xFF80FF80.toInt())
        val colorRow=LinearLayout(context).apply { gravity=Gravity.CENTER }
        colors.forEach { c -> colorRow.addView(TextView(context).apply { text="●"; textSize=30f; setTextColor(c); setPadding(8,0,8,0); setOnClickListener { prefs.edit().putInt("textColor",c).apply(); applyPreferences() } }) }
        content.addView(colorRow)
        val bgLabel=TextView(context).apply { text="خلفية النافذة"; setTextColor(Color.WHITE); textSize=14f; setPadding(0,12,0,4) }; content.addView(bgLabel)
        val backgrounds=listOf(0xE8101738.toInt(),0xE8003158.toInt(),0xE83B1768.toInt(),0xE800554B.toInt(),0xE8402020.toInt())
        val bgRow=LinearLayout(context).apply { gravity=Gravity.CENTER }
        backgrounds.forEach { c -> bgRow.addView(TextView(context).apply { text="●"; textSize=30f; setTextColor(c); setPadding(8,0,8,0); setOnClickListener { prefs.edit().putInt("backgroundColor",c).apply(); applyPreferences() } }) }
        content.addView(bgRow)
        val dialog = AlertDialog.Builder(context).setTitle("إعدادات نافذة الترجمة")
            .setView(ScrollView(context).apply { addView(content) }).setPositiveButton("تم", null).create()
        dialog.window?.setType(if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else WindowManager.LayoutParams.TYPE_PHONE)
        dialog.show()
    }

    fun render(source:String, translated:String, finalized:Boolean) {
        val mode=prefs.getInt("mode",0)
        val display=when(mode) { 1 -> source; 2 -> listOf(source,translated).filter{it.isNotBlank()}.joinToString("\n"); else -> translated }
        if (display.isBlank()) return
        if (finalized || blocks.isEmpty()) blocks.add(display) else blocks[blocks.lastIndex]=display
        text.text=blocks.takeLast(prefs.getInt("lines",2).coerceIn(1,6)).joinToString("\n\n")
        if (!visible) show()
    }
    companion object { const val PREFS="motarjem_window_settings" }
}
