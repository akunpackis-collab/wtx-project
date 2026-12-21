package com.wtx.toolsgame

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import com.wtx.toolsgame.games.GameDetector
import com.wtx.toolsgame.games.GameStore

/** Daftar aplikasi dengan kotak centang: mode "games" (kelola daftar game) atau "exclude" (kecualikan dari tutup paksa/hapus cache). */
class AppPickerActivity : Activity() {

    private class Item(val pkg: String, val label: String)

    private lateinit var all: List<Item>
    private var shown: List<Item> = emptyList()
    private val checked = HashSet<String>()
    private lateinit var auto: Set<String>
    private var exclude = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        exclude = intent.getStringExtra("mode") == "exclude"
        val bg = Color.parseColor("#FF100A0C")
        window.statusBarColor = bg
        window.navigationBarColor = bg
        val dp = resources.displayMetrics.density

        val pm = packageManager
        all = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { Item(it.activityInfo.packageName, it.loadLabel(pm).toString()) }
            .filter { it.pkg != packageName }
            .distinctBy { it.pkg }
            .sortedBy { it.label.lowercase() }
        auto = GameDetector.installed(this).map { it.pkg }.toSet()
        checked.addAll(if (exclude) GameStore.excluded(this) else GameStore.games(this, auto))
        shown = all

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
            setPadding((16 * dp).toInt(), (28 * dp).toInt(), (16 * dp).toInt(), 0)
        }
        root.addView(TextView(this).apply {
            text = if (exclude) "Kecualikan app" else "Kelola game"
            textSize = 22f; setTextColor(Color.WHITE)
        })
        root.addView(TextView(this).apply {
            text = if (exclude) "Aplikasi yang dicentang tidak akan ditutup paksa dan cache-nya tidak dihapus."
            else "Centang aplikasi yang dianggap game. Boost dan panel melayang aktif untuk game yang dicentang."
            textSize = 12f; setTextColor(Color.parseColor("#FF9E8A8C")); setPadding(0, (4 * dp).toInt(), 0, (8 * dp).toInt())
        })
        val search = EditText(this).apply {
            hint = "Cari aplikasi"; setTextColor(Color.WHITE); setHintTextColor(Color.GRAY); isSingleLine = true
        }
        root.addView(search)

        val list = ListView(this)
        val adapter = object : BaseAdapter() {
            override fun getCount() = shown.size
            override fun getItem(i: Int) = shown[i]
            override fun getItemId(i: Int) = i.toLong()
            override fun getView(i: Int, convert: View?, parent: ViewGroup): View {
                val item = shown[i]
                val row = LinearLayout(this@AppPickerActivity).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, (8 * dp).toInt(), 0, (8 * dp).toInt())
                }
                val box = CheckBox(this@AppPickerActivity).apply { isChecked = item.pkg in checked; isClickable = false; isFocusable = false }
                val texts = LinearLayout(this@AppPickerActivity).apply { orientation = LinearLayout.VERTICAL }
                texts.addView(TextView(this@AppPickerActivity).apply { text = item.label; textSize = 15f; setTextColor(Color.WHITE) })
                texts.addView(TextView(this@AppPickerActivity).apply { text = item.pkg; textSize = 11f; setTextColor(Color.parseColor("#FF9E8A8C")) })
                row.addView(box)
                row.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
                return row
            }
        }
        list.adapter = adapter
        list.setOnItemClickListener { _, _, i, _ ->
            val item = shown[i]
            val on = checked.add(item.pkg)
            if (!on) checked.remove(item.pkg)
            if (exclude) GameStore.setExcluded(this, item.pkg, on) else GameStore.setGame(this, item.pkg, on, auto)
            adapter.notifyDataSetChanged()
        }
        search.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                val q = s?.toString().orEmpty().trim().lowercase()
                shown = if (q.isEmpty()) all else all.filter { it.label.lowercase().contains(q) || it.pkg.contains(q) }
                adapter.notifyDataSetChanged()
            }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        root.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
    }
}
