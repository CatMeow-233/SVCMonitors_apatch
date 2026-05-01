package com.svcmonitor.app

import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModelProvider

class DashboardFragment : Fragment() {
    private lateinit var vm: MainViewModel
    private lateinit var tvStatus: TextView
    private lateinit var tvVersion: TextView
    private lateinit var tvUid: TextView
    private lateinit var tvEventCount: TextView
    private lateinit var tvMonState: TextView
    private lateinit var tvMsg: TextView
    private lateinit var btnStartStop: Button
    private lateinit var etAppSearch: EditText
    private lateinit var spinnerApp: Spinner
    private lateinit var tvDashNrCount: TextView
    private lateinit var tvDashNrList: TextView
    private lateinit var llSelectedNrs: LinearLayout
    private lateinit var etNrQuickAdd: EditText
    private lateinit var etSyscallSearch: EditText
    private lateinit var llSyscallSearchResults: LinearLayout
    private lateinit var switchExportSymbolized: Switch
    private lateinit var switchExportFullStack: Switch
    private lateinit var etSuperKey: EditText
    private val selectedNrViews = LinkedHashMap<Int, View>()

    private var appList: List<AppInfo> = emptyList()
    private var appSearchQuery: String = ""
    private var hideSystemApps = false
    private var onlyLaunchableApps = false
    private val prefs by lazy { requireContext().getSharedPreferences("svcmon_prefs", android.content.Context.MODE_PRIVATE) }

    private val cPrimary = Color.parseColor("#1565C0")
    private val cBg = Color.parseColor("#F5F5F5")
    private val cCard = Color.WHITE
    private val cText = Color.parseColor("#212121")
    private val cSecondary = Color.parseColor("#757575")
    private val cGreen = Color.parseColor("#2E7D32")
    private val cRed = Color.parseColor("#C62828")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        vm = ViewModelProvider(requireActivity())[MainViewModel::class.java]
        hideSystemApps = prefs.getBoolean("hide_system_apps", false)
        onlyLaunchableApps = prefs.getBoolean("only_launchable_apps", false)
        appList = loadVisibleApps("")
        KpmBridge.setSuperKey(prefs.getString("super_key", "") ?: "")
    }

    override fun onCreateView(
        inflater: android.view.LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val sv = ScrollView(requireContext()).apply {
            setBackgroundColor(cBg)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        val col = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(16))
        }

        col.addView(makeCard {
            addView(makeLabel("模块状态"))
            tvStatus = makeValue("未知"); addView(tvStatus)
            tvVersion = makeValue("版本: -"); addView(tvVersion)
            tvUid = makeValue("目标 UID: -"); addView(tvUid)
            tvEventCount = makeValue("事件数: 0"); addView(tvEventCount)
            tvMonState = makeValue("状态: 未启动").apply { setTextColor(cSecondary) }; addView(tvMonState)
            tvMsg = makeValue("提示: -").apply {
                setTextColor(cSecondary)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            }
            addView(tvMsg)
        })

        col.addView(makeCard {
            addView(makeLabel("SuperKey"))
            etSuperKey = EditText(requireContext()).apply {
                hint = "输入 superKey"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setText(prefs.getString("super_key", "") ?: "")
                setSingleLine(true)
            }
            addView(etSuperKey)
            addView(Button(requireContext()).apply {
                text = "保存 SuperKey"
                isAllCaps = false
                setOnClickListener {
                    val key = etSuperKey.text.toString().trim()
                    prefs.edit().putString("super_key", key).apply()
                    KpmBridge.setSuperKey(key)
                    tvMsg.text = if (key.isNotEmpty()) "提示: SuperKey 已保存" else "提示: SuperKey 已清空"
                }
            })
        })

        col.addView(makeCard {
            addView(makeLabel("步骤 1: 选择目标应用"))
            etAppSearch = EditText(requireContext()).apply {
                hint = "搜索应用名 / 包名"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                    override fun afterTextChanged(s: Editable?) {
                        appSearchQuery = s.toString().trim()
                        refreshAppSpinner()
                    }
                })
            }
            addView(etAppSearch)
            spinnerApp = Spinner(requireContext()).apply {
                onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                    override fun onItemSelected(parent: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                        vm.selectedApp = if (pos > 0) appList[pos - 1] else null
                    }
                    override fun onNothingSelected(parent: AdapterView<*>?) {}
                }
            }
            addView(spinnerApp)
            refreshAppSpinner()
        })

        col.addView(makeCard {
            addView(makeLabel("步骤 2: 已选系统调用"))
            tvDashNrCount = makeValue("已选: 0 个系统调用"); addView(tvDashNrCount)
            tvDashNrList = makeValue("NR列表: (空)").apply {
                maxLines = 6
                ellipsize = TextUtils.TruncateAt.END
            }
            addView(tvDashNrList)
            llSelectedNrs = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(6), 0, 0)
            }
            addView(llSelectedNrs)
        })

        col.addView(makeCard {
            addView(makeLabel("步骤 2.1: 快速选择系统调用"))
            addView(Button(requireContext()).apply {
                text = "逆向基础"
                isAllCaps = false
                setOnClickListener { applyPreset("re_basic") }
            })
            addView(Button(requireContext()).apply {
                text = "文件读写"
                isAllCaps = false
                setOnClickListener { vm.setNrs(RuleSets.FILE_IO.toList()) }
            })
            addView(Button(requireContext()).apply {
                text = "网络通信"
                isAllCaps = false
                setOnClickListener { vm.setNrs(RuleSets.NETWORK.toList()) }
            })
            addView(Button(requireContext()).apply {
                text = "进程操作"
                isAllCaps = false
                setOnClickListener { vm.setNrs(RuleSets.PROCESS.toList()) }
            })
            addView(Button(requireContext()).apply {
                text = "内存操作"
                isAllCaps = false
                setOnClickListener { vm.setNrs(RuleSets.MEMORY.toList()) }
            })
            addView(Button(requireContext()).apply {
                text = "反调试"
                isAllCaps = false
                setOnClickListener { vm.setNrs(RuleSets.ANTI_DEBUG.toList()) }
            })
            etNrQuickAdd = EditText(requireContext()).apply {
                hint = "手动输入 NR，例如 56"
                inputType = android.text.InputType.TYPE_CLASS_NUMBER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            }
            addView(etNrQuickAdd)
            val row = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            row.addView(Button(requireContext()).apply {
                text = "添加 NR"
                isAllCaps = false
                setOnClickListener {
                    val nr = etNrQuickAdd.text.toString().trim().toIntOrNull() ?: return@setOnClickListener
                    vm.addNr(nr)
                    etNrQuickAdd.text.clear()
                }
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            row.addView(Button(requireContext()).apply {
                text = "清空选择"
                isAllCaps = false
                setOnClickListener { vm.disableAll() }
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            addView(row)

            etSyscallSearch = EditText(requireContext()).apply {
                hint = "搜索系统调用名 / NR / 描述，例如 ptrace"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                    override fun afterTextChanged(s: Editable?) {
                        renderSyscallSearchResults(s.toString())
                    }
                })
            }
            addView(etSyscallSearch)
            llSyscallSearchResults = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(6), 0, 0)
            }
            addView(llSyscallSearchResults)
        })

        col.addView(makeCard {
            addView(makeLabel("导出选项"))
            switchExportSymbolized = Switch(requireContext()).apply {
                text = "导出符号化 so+offset"
                isChecked = prefs.getBoolean("export_symbolized", true)
                setOnCheckedChangeListener { _, checked ->
                    prefs.edit().putBoolean("export_symbolized", checked).apply()
                }
            }
            addView(switchExportSymbolized)
            switchExportFullStack = Switch(requireContext()).apply {
                text = "导出完整 bt 调用栈"
                isChecked = prefs.getBoolean("export_full_stack", false)
                setOnCheckedChangeListener { _, checked ->
                    prefs.edit().putBoolean("export_full_stack", checked).apply()
                }
            }
            addView(switchExportFullStack)
            addView(makeValue("关闭符号化会只导出 raw/module/offset 空字段，速度更快；完整 bt 会导出 KPM 已采集的全部 bt 地址。"))
        })

        col.addView(makeCard {
            addView(makeLabel("步骤 3: 启动监控"))
            btnStartStop = Button(requireContext()).apply {
                text = "一键启用监控"
                setBackgroundColor(cGreen)
                setTextColor(Color.WHITE)
                setOnClickListener { onStartStopClick() }
            }
            addView(btnStartStop)
        })

        sv.addView(col)
        return sv
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        vm.status.observe(viewLifecycleOwner) { s ->
            if (s != null) {
                tvVersion.text = "版本: ${s.version}"
                tvUid.text = "目标 UID: ${if (s.targetUid >= 0) s.targetUid.toString() else "全部"}"
                tvStatus.text = if (s.enabled) "已启用" else "已禁用"
                tvStatus.setTextColor(if (s.enabled) cGreen else cRed)
                tvDashNrCount.text = "已选: ${s.nrCount} 个系统调用"
                tvDashNrList.text = "NR列表: ${s.nrList.joinToString(", ") { "${StatusParser.nrToName(it)}($it)" }}"
                renderSelectedNrs(s.nrList)
            }
        }
        vm.monitoring.observe(viewLifecycleOwner) { mon ->
            if (mon) {
                tvMonState.text = "状态: 监控中"
                tvMonState.setTextColor(cGreen)
                btnStartStop.text = "停止监控"
                btnStartStop.setBackgroundColor(cRed)
            } else {
                tvMonState.text = "状态: 未启动"
                tvMonState.setTextColor(cSecondary)
                btnStartStop.text = "一键启用监控"
                btnStartStop.setBackgroundColor(cGreen)
            }
        }
        vm.eventCount.observe(viewLifecycleOwner) { count ->
            tvEventCount.text = "事件数: $count"
        }
        vm.toast.observe(viewLifecycleOwner) { msg ->
            if (msg != null) {
                tvMsg.text = "提示: $msg"
                vm.toastConsumed()
            }
        }
        renderSyscallSearchResults("")
    }

    private fun onStartStopClick() {
        if (vm.monitoring.value == true) {
            vm.stopMonitoring()
            return
        }
        val app = vm.selectedApp ?: run {
            tvMsg.text = "提示: 请先选择目标应用"
            return
        }
        vm.startMonitoring(app.uid)
    }

    private fun applyPreset(presetId: String) {
        vm.selectedPreset = presetId
        vm.applyPreset(presetId)
    }

    private fun renderSelectedNrs(nrs: List<Int>) {
        if (!this::llSelectedNrs.isInitialized) return
        val wanted = nrs.sorted()
        val wantedSet = wanted.toSet()
        val toRemove = selectedNrViews.keys.filter { it !in wantedSet }
        toRemove.forEach { nr ->
            val view = selectedNrViews.remove(nr)
            if (view != null) llSelectedNrs.removeView(view)
        }
        if (wanted.isEmpty()) {
            if (selectedNrViews.isEmpty()) {
                llSelectedNrs.removeAllViews()
                llSelectedNrs.addView(makeValue("未选择任何系统调用"))
            }
            return
        }
        if (selectedNrViews.isEmpty() && llSelectedNrs.childCount == 1) {
            val only = llSelectedNrs.getChildAt(0)
            if (only is TextView && only.text == "未选择任何系统调用") llSelectedNrs.removeAllViews()
        }
        wanted.forEachIndexed { index, nr ->
            val existing = selectedNrViews[nr]
            if (existing == null) {
                val row = buildSelectedNrRow(nr)
                selectedNrViews[nr] = row
                llSelectedNrs.addView(row, index)
            } else {
                val currentIndex = llSelectedNrs.indexOfChild(existing)
                if (currentIndex != index) {
                    llSelectedNrs.removeView(existing)
                    llSelectedNrs.addView(existing, index)
                }
            }
        }
    }

    private fun buildSelectedNrRow(nr: Int): View {
        return LinearLayout(requireContext()).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(2), 0, dp(2))
            addView(TextView(requireContext()).apply {
                text = "${StatusParser.nrToName(nr)}($nr)"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTextColor(cText)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            addView(Button(requireContext()).apply {
                text = "删除"
                isAllCaps = false
                setOnClickListener {
                    removeSelectedNrImmediately(nr)
                    vm.removeNr(nr)
                }
            })
        }
    }

    private fun removeSelectedNrImmediately(nr: Int) {
        val view = selectedNrViews.remove(nr) ?: return
        llSelectedNrs.removeView(view)
        val remain = selectedNrViews.keys.sorted()
        tvDashNrCount.text = "已选: ${remain.size} 个系统调用"
        tvDashNrList.text = if (remain.isEmpty()) {
            "NR列表: (空)"
        } else {
            "NR列表: ${remain.joinToString(", ") { "${StatusParser.nrToName(it)}($it)" }}"
        }
        if (remain.isEmpty()) {
            llSelectedNrs.addView(makeValue("未选择任何系统调用"))
        }
    }

    private fun renderSyscallSearchResults(query: String) {
        if (!this::llSyscallSearchResults.isInitialized) return
        llSyscallSearchResults.removeAllViews()
        val q = query.trim().lowercase()
        if (q.isBlank()) {
            llSyscallSearchResults.addView(makeValue("输入名称、NR 或描述搜索；例如 ptrace / 117 / 进程调试。"))
            return
        }
        val matches = StatusParser.categories
            .flatMap { category -> category.syscalls.map { category.name to it } }
            .filter { (_, syscall) ->
                syscall.nr.toString().contains(q) ||
                    syscall.name.lowercase().contains(q) ||
                    syscall.description.lowercase().contains(q)
            }
            .take(12)
        if (matches.isEmpty()) {
            llSyscallSearchResults.addView(makeValue("无匹配系统调用"))
            return
        }
        for ((category, syscall) in matches) {
            val row = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(2), 0, dp(2))
            }
            row.addView(TextView(requireContext()).apply {
                text = "${syscall.name}(${syscall.nr})\n$category · ${syscall.description}"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTextColor(cText)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            row.addView(Button(requireContext()).apply {
                text = "选择"
                isAllCaps = false
                setOnClickListener {
                    vm.addNr(syscall.nr)
                    tvMsg.text = "提示: 已添加 ${syscall.name}(${syscall.nr})"
                }
            })
            llSyscallSearchResults.addView(row)
        }
    }

    private fun loadVisibleApps(query: String): List<AppInfo> {
        return if (query.isBlank()) {
            AppResolver.getAllApps(requireContext(), hideSystemApps, onlyLaunchableApps)
        } else {
            AppResolver.searchApps(requireContext(), query, hideSystemApps, onlyLaunchableApps)
        }
    }

    private fun refreshAppSpinner() {
        val prevUid = vm.selectedApp?.uid
        appList = loadVisibleApps(appSearchQuery)
        val names = listOf("— 请选择 —") + appList.map { "${it.label} (${it.packageName})" }
        spinnerApp.adapter = android.widget.ArrayAdapter(requireContext(), android.R.layout.simple_spinner_dropdown_item, names)
        val idx = if (prevUid != null) appList.indexOfFirst { it.uid == prevUid } else -1
        if (idx >= 0) {
            spinnerApp.setSelection(idx + 1, false)
            vm.selectedApp = appList[idx]
        } else {
            spinnerApp.setSelection(0, false)
            vm.selectedApp = null
        }
    }

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    private fun makeCard(block: LinearLayout.() -> Unit): LinearLayout {
        return LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(cCard)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
            elevation = dp(2).toFloat()
            block()
        }
    }

    private fun makeLabel(text: String): TextView {
        return TextView(requireContext()).apply {
            this.text = text
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTextColor(cPrimary)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, dp(6))
        }
    }

    private fun makeValue(text: String): TextView {
        return TextView(requireContext()).apply {
            this.text = text
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(cText)
            setPadding(0, dp(2), 0, dp(2))
        }
    }
}
