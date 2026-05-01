package com.svcmonitor.app

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.FileProvider
import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class EventsFragment : Fragment() {
    private lateinit var vm: MainViewModel
    private lateinit var tvEvtCount: TextView
    private lateinit var etEventSearch: EditText
    private lateinit var eventAdapter: EventAdapter
    private var lastEventsAll: List<StatusParser.SvcEvent> = emptyList()
    private var visibleEventsSnapshot: List<StatusParser.SvcEvent> = emptyList()
    private var eventSearchQuery: String = ""
    private var renderedEventKey: String = ""
    private var pendingEventRenderJob: Job? = null
    private var pendingSearchJob: Job? = null
    private var lastVisibleEventSeq = -1L

    private val cBg = Color.parseColor("#F5F5F5")
    private val cText = Color.parseColor("#212121")
    private val cRed = Color.parseColor("#C62828")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        vm = ViewModelProvider(requireActivity())[MainViewModel::class.java]
    }

    override fun onCreateView(
        inflater: android.view.LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val root = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(cBg)
        }

        val topBar = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setBackgroundColor(Color.WHITE)
            gravity = Gravity.CENTER_VERTICAL
        }
        tvEvtCount = TextView(requireContext()).apply {
            text = "事件: 0"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(cText)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        topBar.addView(tvEvtCount)
        topBar.addView(Button(requireContext()).apply {
            text = "刷新"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            isAllCaps = false
            setOnClickListener { refreshVisibleEvents(force = true) }
        })
        topBar.addView(Button(requireContext()).apply {
            text = "导出JSON"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            isAllCaps = false
            setOnClickListener { exportSymbolized(json = true) }
        })
        topBar.addView(Button(requireContext()).apply {
            text = "导出CSV"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            isAllCaps = false
            setOnClickListener { exportSymbolized(json = false) }
        })
        topBar.addView(Button(requireContext()).apply {
            text = "清空"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(cRed)
            isAllCaps = false
            setOnClickListener { vm.clearEvents() }
        })
        root.addView(topBar)

        etEventSearch = EditText(requireContext()).apply {
            hint = "搜索事件"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setSingleLine(true)
            setPadding(dp(12), dp(4), dp(12), dp(4))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    eventSearchQuery = s.toString().trim()
                    vm.setSearchQuery(eventSearchQuery)
                    pendingSearchJob?.cancel()
                    pendingSearchJob = viewLifecycleOwner.lifecycleScope.launch {
                        delay(250)
                        refreshVisibleEvents(force = true)
                    }
                }
            })
        }
        root.addView(etEventSearch, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        val rv = RecyclerView(requireContext()).apply {
            layoutManager = LinearLayoutManager(requireContext())
            setPadding(dp(8), dp(4), dp(8), dp(8))
            clipToPadding = false
            itemAnimator = null
            setHasFixedSize(true)
            setItemViewCacheSize(24)
        }
        eventAdapter = EventAdapter(
            onPidClick = { },
            onEventClick = { evt -> EventDetailDialog.show(parentFragmentManager, evt) }
        )
        rv.adapter = eventAdapter
        root.addView(rv, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            0,
            1f
        ))

        return root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        vm.eventCount.observe(viewLifecycleOwner) { count -> tvEvtCount.text = "事件: $count" }
        vm.events.observe(viewLifecycleOwner) { events ->
            lastEventsAll = events
            pendingEventRenderJob?.cancel()
            pendingEventRenderJob = viewLifecycleOwner.lifecycleScope.launch {
                delay(500)
                refreshVisibleEvents(force = false)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshVisibleEvents(force = true)
    }

    private fun updateEventList(events: List<StatusParser.SvcEvent>) {
        val limit = if (eventSearchQuery.isNotBlank()) 60 else 50
        val display = events.takeLast(limit).asReversed()
        val key = "${display.firstOrNull()?.seq ?: -1}:${display.lastOrNull()?.seq ?: -1}:${display.size}"
        if (key == renderedEventKey) return
        renderedEventKey = key
        eventAdapter.submitList(display)
    }

    private fun filterEvents(events: List<StatusParser.SvcEvent>): List<StatusParser.SvcEvent> {
        val q = eventSearchQuery.trim()
        if (q.isEmpty()) return events
        val lq = q.lowercase()
        val out = ArrayList<StatusParser.SvcEvent>()
        for (e in events) {
            val hit = e.name.lowercase().contains(lq) ||
                e.comm.lowercase().contains(lq) ||
                e.desc.lowercase().contains(lq) ||
                e.nr.toString().contains(q) ||
                e.tgid.toString().contains(q) ||
                e.pid.toString().contains(q) ||
                e.uid.toString().contains(q) ||
                e.seq.toString().contains(q) ||
                e.ret.toString().contains(q)
            if (hit) out.add(e)
        }
        return out
    }

    private fun refreshVisibleEvents(force: Boolean) {
        val visible = filterEvents(lastEventsAll)
        val latestSeq = visible.lastOrNull()?.seq ?: -1L
        if (!force && latestSeq == lastVisibleEventSeq && visible.size == visibleEventsSnapshot.size) return
        visibleEventsSnapshot = visible
        lastVisibleEventSeq = latestSeq
        renderedEventKey = ""
        updateEventList(visible)
    }

    private fun exportSymbolized(json: Boolean) {
        val snapshot = visibleEventsSnapshot.ifEmpty { filterEvents(lastEventsAll) }
        if (snapshot.isEmpty()) return
        viewLifecycleOwner.lifecycleScope.launch {
            val file = withContext(Dispatchers.IO) {
                val exporter = LogExporter(requireContext().applicationContext)
                if (json) exporter.exportJson(snapshot) else exporter.exportCsv(snapshot)
            }
            shareFile(file, if (json) "application/json" else "text/csv")
        }
    }

    private fun shareFile(file: java.io.File, mimeType: String) {
        val uri = FileProvider.getUriForFile(requireContext(), "${requireContext().packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(intent, "分享导出文件"))
    }

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()
}
