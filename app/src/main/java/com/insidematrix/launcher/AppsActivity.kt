package com.insidematrix.launcher

import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AppsActivity : AppCompatActivity() {
    private lateinit var prefs: Prefs
    private lateinit var icons: IconEngine
    private lateinit var palette: Palette
    private var all = emptyList<AppItem>()
    private var shown = emptyList<AppItem>()
    private var query = ""
    private var withHidden = false
    private val adapter = Grid()

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        prefs = Prefs(this); icons = IconEngine(this, prefs); palette = prefs.palette()
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(palette.ground))
        val root = column().apply { setPadding(dp(20), dp(16), dp(20), 0) }
        val bar = row()
        val search = EditText(this).apply {
            hint = "Cerca tra le app"; setSingleLine(); textSize = 20f; setTextColor(palette.ink); setHintTextColor(palette.muted)
            background = panel(palette, palette.panel, 12); setPadding(dp(18), 0, dp(18), 0)
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable) { query = s.toString().trim(); filter() }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            })
        }
        bar.addView(search, lp(0, dp(60), 1f))
        bar.addView(label("Nascoste", 18f, palette.ink, true).apply {
            gravity = Gravity.CENTER; background = panel(palette, palette.panel, 12); setPadding(dp(18), 0, dp(18), 0)
            setOnClickListener { withHidden = !withHidden; text = if (withHidden) "Tutte" else "Nascoste"; filter() }
        }, lp(-2, dp(60)).apply { marginStart = dp(12) })
        root.addView(bar, lp(-1, -2))
        val list = RecyclerView(this).apply {
            layoutManager = GridLayoutManager(this@AppsActivity, prefs.columns); adapter = this@AppsActivity.adapter
            clipToPadding = false; setPadding(0, dp(14), 0, dp(20))
        }
        root.addView(list, lp(-1, 0, 1f))
        setContentView(root)
        search.clearFocus(); root.isFocusableInTouchMode = true; root.requestFocus()
    }

    override fun onResume() {
        super.onResume()
        icons.invalidate()
        lifecycleScope.launch { all = withContext(Dispatchers.Default) { Apps.load(this@AppsActivity) }; filter() }
    }

    override fun onWindowFocusChanged(has: Boolean) { super.onWindowFocusChanged(has); if (has) fullScreen() }

    private fun filter() {
        val hidden = prefs.hidden
        shown = all.filter { (it.component in hidden) == withHidden && it.label.contains(query, true) }
        adapter.notifyDataSetChanged()
    }

    private fun menu(a: AppItem) {
        val docked = a.component in prefs.dock
        val hidden = a.component in prefs.hidden
        val items = arrayOf(
            if (docked) "Togli dalla barra" else "Aggiungi alla barra", "Cambia icona",
            if (hidden) "Mostra di nuovo" else "Nascondi", "Informazioni app", "Disinstalla"
        )
        AlertDialog.Builder(this).setTitle(a.label).setItems(items) { _, i ->
            when (i) {
                0 -> when {
                    docked -> prefs.dock = prefs.dock - a.component
                    prefs.dock.size >= 10 -> Toast.makeText(this, "La barra tiene dieci app. Togline una prima.", Toast.LENGTH_LONG).show()
                    else -> prefs.dock = prefs.dock + a.component
                }
                1 -> startActivity(Intent(this, IconPickActivity::class.java).putExtra("component", a.component).putExtra("label", a.label))
                2 -> { prefs.hidden = if (hidden) prefs.hidden - a.component else prefs.hidden + a.component; filter() }
                3 -> startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${a.name.packageName}")))
                4 -> startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:${a.name.packageName}")))
            }
        }.show()
    }

    private inner class Cell(val box: LinearLayout, val icon: ImageView, val name: TextView) : RecyclerView.ViewHolder(box) { var job: Job? = null }

    private inner class Grid : RecyclerView.Adapter<Cell>() {
        override fun getItemCount() = shown.size
        override fun onCreateViewHolder(p: ViewGroup, t: Int): Cell {
            val b = column().apply { gravity = Gravity.CENTER; setPadding(dp(4), dp(12), dp(4), dp(12)); isFocusable = true; layoutParams = ViewGroup.LayoutParams(-1, -2) }
            val i = ImageView(this@AppsActivity)
            val n = label("", 17f, palette.ink, true).apply { gravity = Gravity.CENTER }
            b.addView(i, lp(dp(prefs.iconScale), dp(prefs.iconScale))); b.addView(n, lp(-1, -2).apply { topMargin = dp(8) })
            return Cell(b, i, n)
        }
        override fun onBindViewHolder(c: Cell, pos: Int) {
            val a = shown[pos]
            c.name.text = a.label; c.icon.setImageDrawable(null); c.job?.cancel()
            c.job = lifecycleScope.launch { c.icon.setImageBitmap(withContext(Dispatchers.Default) { icons.icon(a.component, dp(prefs.iconScale)) }) }
            c.box.setOnClickListener { if (Apps.launch(this@AppsActivity, a.name)) finish() }
            c.box.setOnLongClickListener { menu(a); true }
        }
    }
}

/** One app's icon: from an installed pack, from a picture, or back to the automatic one. */
class IconPickActivity : AppCompatActivity() {
    private lateinit var prefs: Prefs
    private lateinit var component: String
    private var names = emptyList<String>()
    private var pack: IconPack? = null
    private val picture = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { u ->
        if (u != null) { keep(u); save("image|$u") }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        prefs = Prefs(this)
        component = intent.getStringExtra("component") ?: return finish()
        val palette = prefs.palette()
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(palette.ground))
        val root = column().apply { setPadding(dp(20), dp(16), dp(20), 0) }
        root.addView(label("Icona di ${intent.getStringExtra("label")}", 28f, palette.ink, true))
        val list = RecyclerView(this).apply { layoutManager = GridLayoutManager(this@IconPickActivity, 9) }
        val chips = row()
        fun chip(s: String, f: () -> Unit) = chips.addView(label(s, 18f, palette.ink, true).apply {
            gravity = Gravity.CENTER; background = panel(palette, palette.panel, 12); setPadding(dp(18), 0, dp(18), 0); setOnClickListener { f() }
        }, lp(-2, dp(60)).apply { marginEnd = dp(10) })
        chip("Automatica") { save(null) }
        chip("Da un’immagine") { picture.launch(arrayOf("image/*")) }
        val packs = IconPack.installed(this)
        packs.forEach { (pkg, title) -> chip(title) { load(pkg, list) } }
        root.addView(android.widget.HorizontalScrollView(this).apply { addView(chips) }, lp(-1, -2).apply { topMargin = dp(12); bottomMargin = dp(12) })
        if (packs.isEmpty()) root.addView(label("Nessun pacchetto di icone installato. Installane uno compatibile con Nova o ADW e comparirà qui.", 18f, palette.muted, false, 3))
        root.addView(list, lp(-1, 0, 1f))
        setContentView(root)
        (prefs.iconPack ?: packs.firstOrNull()?.first)?.let { load(it, list) }
    }

    override fun onWindowFocusChanged(has: Boolean) { super.onWindowFocusChanged(has); if (has) fullScreen() }

    private fun load(pkg: String, list: RecyclerView) {
        lifecycleScope.launch {
            pack = withContext(Dispatchers.Default) { try { IconPack(this@IconPickActivity, pkg) } catch (e: Exception) { null } }
            names = pack?.map?.values?.distinct()?.sorted().orEmpty()
            list.adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
                override fun getItemCount() = names.size
                override fun onCreateViewHolder(p: ViewGroup, t: Int) = object : RecyclerView.ViewHolder(ImageView(this@IconPickActivity).apply {
                    layoutParams = ViewGroup.LayoutParams(-1, dp(88)); setPadding(dp(10), dp(10), dp(10), dp(10))
                }) {}
                override fun onBindViewHolder(h: RecyclerView.ViewHolder, i: Int) {
                    (h.itemView as ImageView).setImageDrawable(pack?.drawable(names[i]))
                    h.itemView.contentDescription = names[i]
                    h.itemView.setOnClickListener { save("pack|$pkg|${names[i]}") }
                }
            }
        }
    }

    private fun save(v: String?) { prefs.setIconFor(component, v); finish() }
}

/** Keeps access to a picked file after a restart. */
fun android.app.Activity.keep(u: Uri) = try {
    contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION)
} catch (e: SecurityException) { }
