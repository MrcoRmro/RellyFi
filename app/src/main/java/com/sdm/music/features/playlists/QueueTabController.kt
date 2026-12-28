package com.sdm.music

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.lifecycle.LifecycleCoroutineScope
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap

class QueueAdapter(
    var songs: MutableList<String>,
    private var currentIndexProvider: () -> Int,
    private var themeProvider: () -> ThemeColors,
    private val dp: (Int) -> Int,
    private val onItemClick: (Int) -> Unit,
    private val onStartDrag: (RecyclerView.ViewHolder) -> Unit,
    private val loadCover: (String, ImageView) -> Unit,
    private val onListUpdated: (List<String>) -> Unit = {}
) : RecyclerView.Adapter<QueueAdapter.QueueViewHolder>() {

    fun updateList(newList: MutableList<String>) { this.songs = newList; onListUpdated(newList); notifyDataSetChanged() }

    class QueueViewHolder(val layout: LinearLayout) : RecyclerView.ViewHolder(layout) {
        val imgCover: ImageView = layout.getChildAt(0) as ImageView
        val txtSongName: TextView = layout.getChildAt(1) as TextView
        val txtHandle: TextView = layout.getChildAt(2) as TextView
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): QueueViewHolder {
        val row = LinearLayout(parent.context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            markSkipMonoTree()
            layoutParams = RecyclerView.LayoutParams(
                RecyclerView.LayoutParams.MATCH_PARENT,
                RecyclerView.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, dp(3)) }
            attachElasticPressFeedback(0.98f)
        }
        val img = ImageView(parent.context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(50), dp(50)).apply { marginEnd = dp(12) }
            scaleType = ImageView.ScaleType.CENTER_CROP
            clipToOutline = true
            outlineProvider = SharedOutlines.rounded(dp(14).toFloat())
        }
        val txtName = TextView(parent.context).apply {
            textSize = 14.5f
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val txtHandle = TextView(parent.context).apply {
            text = "≡"
            textSize = 22f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(12), dp(4), dp(8), dp(4))
        }
        row.addView(img); row.addView(txtName); row.addView(txtHandle)
        return QueueViewHolder(row)
    }

    override fun onBindViewHolder(holder: QueueViewHolder, position: Int) {
        val path = songs[position]
        val theme = themeProvider()
        val isCurrent = position == currentIndexProvider()
        holder.imgCover.setImageBitmap(null)
        holder.imgCover.setBackgroundColor(m3ChipBg(theme, active = false))
        loadCover(path, holder.imgCover)

        val displayTitle = when {
            path.startsWith("LIVE_STREAM|") || path.startsWith("PENDING_YT|") ->
                path.split("|").getOrNull(2)?.replace("_", " ") ?: "Live Audio"
            else ->
                path.substringAfterLast("/").substringBeforeLast(".").replace("_", " ")
        }
        holder.txtSongName.text = displayTitle
        holder.txtSongName.setTextColor(neutralPrimaryInk(theme))
        holder.txtSongName.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        holder.txtSongName.typeface = if (isCurrent) Typeface.DEFAULT_BOLD else Typeface.create("sans-serif-medium", Typeface.NORMAL)

        holder.txtHandle.setTextColor(if (isCurrent) neutralPrimaryInk(theme) else neutralSecondaryInk(theme, 0.72f))
        holder.txtHandle.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)

        applyM3SegmentedBackground(holder.layout, position, songs.size, theme, dp, isActive = isCurrent, outerDp = 22, innerDp = 8, onElevatedSurface = true)
        holder.layout.setOnClickListener {
            val pos = holder.adapterPosition
            if (pos != RecyclerView.NO_POSITION) onItemClick(pos)
        }
        holder.txtHandle.setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN) onStartDrag(holder)
            false
        }
    }

    override fun getItemCount(): Int = songs.size

    fun onItemMove(fromPosition: Int, toPosition: Int) {
        if (fromPosition < toPosition) { for (i in fromPosition until toPosition) Collections.swap(songs, i, i + 1) } else { for (i in fromPosition downTo toPosition + 1) Collections.swap(songs, i, i - 1) }
        notifyItemMoved(fromPosition, toPosition)
        notifyItemChanged(fromPosition)
        notifyItemChanged(toPosition)
    }
}

/** Vistas de la pestaña Cola (MainActivity las asigna a sus propiedades lateinit). */
class QueueViews(
    val root: LinearLayout,
    val header: TextView,
    val recycler: RecyclerView,
    val adapter: QueueAdapter,
    val touchHelper: ItemTouchHelper
)

class QueueTabController(
    private val activity: Activity,
    private val scope: LifecycleCoroutineScope,
    private val theme: () -> ThemeColors,
    private val dp: (Int) -> Int,
    private val getPlaylistActual: () -> MutableList<String>,
    private val getCurrentIndex: () -> Int,
    private val setCurrentIndex: (Int) -> Unit,
    /** Mueve el ítem en el servicio. Devuelve true si había servicio (y por tanto ya movió la cola). */
    private val moveQueueItemInService: (from: Int, to: Int) -> Boolean,
    private val onQueueItemClicked: (Int) -> Unit,
    private val loadCoverListAsync: (String, ImageView) -> Unit,
    private val extractStreamThumbInfo: (String) -> Pair<String, String>?
) {
    val queueThumbMemoryCache = ConcurrentHashMap<String, Bitmap>()
    private var queuePreloadJob: Job? = null
    var adapter: QueueAdapter? = null
        private set

    /** Construye la vista de Cola. Reutilizable: devuelve todas las piezas para incrustarla donde haga falta. */
    fun buildQueueView(pageLayoutParams: ViewGroup.LayoutParams): QueueViews {
        val root = LinearLayout(activity).apply {
            layoutParams = pageLayoutParams
            orientation = LinearLayout.VERTICAL
            markSkipMonoTree()
            setPadding(dp(16), dp(14), dp(16), dp(12))
        }
        val header = TextView(activity).apply {
            text = "COLA DE REPRODUCCIÓN"
            textSize = 11.5f
            letterSpacing = 0.10f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(4), dp(4), dp(4), dp(12))
        }
        root.addView(header)
        val recycler = RecyclerView(activity).apply {
            layoutManager = LinearLayoutManager(activity)
            clipToPadding = false
            setPadding(0, 0, 0, dp(24))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT)
        }

        lateinit var touchHelper: ItemTouchHelper
        val queueAdapter = QueueAdapter(
            getPlaylistActual(),
            getCurrentIndex,
            theme,
            dp,
            onQueueItemClicked,
            { vh -> touchHelper.startDrag(vh) },
            loadCoverListAsync,
            { lista -> precargarCaratulasCola(lista) }
        )
        adapter = queueAdapter
        recycler.adapter = queueAdapter

        val callback = object : ItemTouchHelper.SimpleCallback(ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0) {
            override fun onMove(r: RecyclerView, vh: RecyclerView.ViewHolder, tgt: RecyclerView.ViewHolder): Boolean {
                val fP = vh.adapterPosition
                val tP = tgt.adapterPosition
                val idx = getCurrentIndex()
                if (fP == idx) setCurrentIndex(tP)
                else if (fP < idx && tP >= idx) setCurrentIndex(idx - 1)
                else if (fP > idx && tP <= idx) setCurrentIndex(idx + 1)
                if (moveQueueItemInService(fP, tP)) {
                    queueAdapter.notifyItemMoved(fP, tP)
                } else {
                    queueAdapter.onItemMove(fP, tP)
                }
                return true
            }
            override fun onSwiped(vh: RecyclerView.ViewHolder, d: Int) {}
            override fun isLongPressDragEnabled(): Boolean = false
            override fun onSelectedChanged(vh: RecyclerView.ViewHolder?, state: Int) { super.onSelectedChanged(vh, state); if (state == ItemTouchHelper.ACTION_STATE_DRAG) { vh?.itemView?.alpha = 0.8f; vh?.itemView?.scaleX = 1.02f; vh?.itemView?.scaleY = 1.02f } }
            override fun clearView(r: RecyclerView, vh: RecyclerView.ViewHolder) { super.clearView(r, vh); vh.itemView.alpha = 1.0f; vh.itemView.scaleX = 1.0f; vh.itemView.scaleY = 1.0f }
        }
        touchHelper = ItemTouchHelper(callback)
        touchHelper.attachToRecyclerView(recycler)
        root.addView(recycler)

        return QueueViews(root, header, recycler, queueAdapter, touchHelper)
    }

    suspend fun getOrFetchQueueThumbnail(entry: String): Bitmap? = withContext(Dispatchers.IO) {
        val (key, thumbUrl) = extractStreamThumbInfo(entry) ?: return@withContext null
        queueThumbMemoryCache[key]?.let { return@withContext it }

        val tempDir = File(activity.cacheDir, "queue_thumbs").apply { mkdirs() }
        val tempFile = File(tempDir, "$key.jpg")

        if (tempFile.exists() && tempFile.length() > 0L) {
            BitmapFactory.decodeFile(tempFile.absolutePath)?.let { bmp ->
                queueThumbMemoryCache[key] = bmp
                return@withContext bmp
            }
        }

        try {
            val conn = (URL(thumbUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 5000
                readTimeout = 5000
                doInput = true
                connect()
            }
            val bytes = conn.inputStream.use { it.readBytes() }
            conn.disconnect()
            if (bytes.isNotEmpty()) {
                tempFile.writeBytes(bytes)
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                if (bmp != null) {
                    queueThumbMemoryCache[key] = bmp
                    return@withContext bmp
                }
            }
        } catch (_: Exception) { }
        null
    }

    fun precargarCaratulasCola(lista: List<String>) {
        val pendientes = lista.mapIndexedNotNull { idx, item ->
            val info = extractStreamThumbInfo(item)
            if (info != null && !queueThumbMemoryCache.containsKey(info.first)) idx to item else null
        }
        if (pendientes.isEmpty()) return

        queuePreloadJob?.cancel()
        queuePreloadJob = scope.launch(Dispatchers.IO) {
            val semaforo = Semaphore(4)
            pendientes.forEach { (idx, item) ->
                launch {
                    semaforo.acquire()
                    try {
                        val bmp = getOrFetchQueueThumbnail(item)
                        if (bmp != null) {
                            withContext(Dispatchers.Main) {
                                val queue = getPlaylistActual()
                                if (adapter != null && idx < queue.size && queue[idx] == item) {
                                    adapter?.notifyItemChanged(idx)
                                }
                            }
                        }
                    } finally {
                        semaforo.release()
                    }
                }
            }
        }
    }
}
