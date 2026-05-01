package com.svcmonitor.app

import android.app.Dialog
import android.os.Bundle
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentManager
import androidx.lifecycle.lifecycleScope
import com.svcmonitor.app.db.SvcEventDb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class EventDetailDialog : DialogFragment() {
    private lateinit var evt: StatusParser.SvcEvent

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val seq = requireArguments().getLong(ARG_SEQ)
        evt = pendingEvents.remove(seq) ?: error("missing event")
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val loading = TextView(requireContext()).apply {
            text = "正在后台解析事件详情..."
            setPadding(32, 32, 32, 32)
        }
        val dialog = AlertDialog.Builder(requireContext())
            .setTitle("${evt.name}(${evt.nr})")
            .setView(loading)
            .setPositiveButton("确定", null)
            .create()

        lifecycleScope.launch(Dispatchers.IO) {
            val detail = buildDetailText(evt, requireContext().applicationContext)
            withContext(Dispatchers.Main) {
                loading.text = detail
            }
        }
        return dialog
    }

    private suspend fun buildEventDetail(evt: StatusParser.SvcEvent): String {
        return buildDetailText(evt, requireContext().applicationContext)
    }

    companion object {
        private const val ARG_SEQ = "seq"
        private val pendingEvents = java.util.concurrent.ConcurrentHashMap<Long, StatusParser.SvcEvent>()

        suspend fun buildDetailText(evt: StatusParser.SvcEvent, appContext: android.content.Context): String {
            val pcResolved = Symbolizer.formatEventAddrSoOffset(evt, evt.pc)
            val callerResolved = Symbolizer.formatEventAddrSoOffset(evt, evt.caller)
            val chainResolved = buildFpCallChainStatic(evt, callerResolved, appContext)
            val kernelBtResolved = if (evt.bt.isNotEmpty()) {
                buildString {
                    var idx = 0
                    for (a in evt.bt) {
                        if (a == 0L) continue
                        appendLine("#$idx ${Symbolizer.formatEventAddrSoOffset(evt, a)}")
                        idx++
                        if (idx >= 16) break
                    }
                }.trim()
            } else {
                ""
            }
            val fdResolved = if (nrUsesFdStatic(evt.nr)) KpmBridge.readProcFdLink(evt.tgid, evt.a0) else ""

            return buildString {
                appendLine("════ 系统调用详情 ════")
                appendLine()
                appendLine("#${evt.seq}  ${evt.name}(${evt.nr})")
                appendLine("分类: ${StatusParser.syscallCategory(evt.nr)}")
                appendLine("TGID: ${evt.tgid}  PID: ${evt.pid}  UID: ${evt.uid}")
                appendLine("进程名: ${evt.comm}")
                appendLine()
                appendLine("pc: $pcResolved")
                appendLine("caller: $callerResolved")
                if (evt.fp != 0L) appendLine("fp: 0x${java.lang.Long.toHexString(evt.fp)}")
                if (evt.sp != 0L) appendLine("sp: 0x${java.lang.Long.toHexString(evt.sp)}")
                if (evt.nr == 220 && evt.cloneFn != 0L) appendLine("clone_fn: ${Symbolizer.formatEventAddrSoOffset(evt, evt.cloneFn)}")
                if (kernelBtResolved.isNotBlank()) {
                    appendLine()
                    appendLine("════ 内核回溯(bt) ════")
                    appendLine(kernelBtResolved)
                }
                if (fdResolved.isNotBlank()) appendLine("fd(${evt.a0}): $fdResolved")
                if (chainResolved.isNotBlank()) {
                    appendLine()
                    appendLine("════ 调用链(FP) ════")
                    appendLine(chainResolved)
                }
                appendLine()
                appendLine("════ 参数 ════")
                appendLine("a0: 0x${java.lang.Long.toHexString(evt.a0)} (${evt.a0})")
                appendLine("a1: 0x${java.lang.Long.toHexString(evt.a1)} (${evt.a1})")
                appendLine("a2: 0x${java.lang.Long.toHexString(evt.a2)} (${evt.a2})")
                appendLine("a3: 0x${java.lang.Long.toHexString(evt.a3)} (${evt.a3})")
                appendLine("a4: 0x${java.lang.Long.toHexString(evt.a4)} (${evt.a4})")
                appendLine("a5: 0x${java.lang.Long.toHexString(evt.a5)} (${evt.a5})")
                appendLine()
                appendLine("════ 解析结果 ════")
                appendLine(evt.desc)
            }
        }

        suspend fun buildFpChain(evt: StatusParser.SvcEvent, callerResolved: String, appContext: android.content.Context): String {
            return buildFpCallChainStatic(evt, callerResolved, appContext)
        }

        private fun nrUsesFdStatic(nr: Int): Boolean {
            return when (nr) {
                57, 62, 63, 64, 65, 66, 71, 80, 29, 46, 45, 43, 25 -> true
                else -> false
            }
        }

        private suspend fun buildFpCallChainStatic(evt: StatusParser.SvcEvent, callerResolved: String, appContext: android.content.Context): String {
            if (evt.tgid <= 0 || evt.fp <= 0L) return ""
            val lines = ArrayList<String>(20)
            if (callerResolved.isNotEmpty() && !callerResolved.contains("(unmapped)") && !callerResolved.startsWith("[anon:")) {
                lines.add("#0 $callerResolved")
            }
            fun stripPtr(v: Long): Long = v and 0x00FFFFFFFFFFFFFFL
            var fp = stripPtr(evt.fp)
            val seen = HashSet<Long>()
            var depth = 0
            while (depth < 16) {
                if (fp == 0L || !seen.add(fp)) break
                val words = KpmBridge.readProcMemQwords(evt.tgid, fp, 2)
                if (words.size < 2) break
                val nextFp = stripPtr(words[0])
                val lr = stripPtr(words[1])
                if (lr == 0L) break
                val lrResolved = Symbolizer.formatEventAddrSoOffset(evt, lr)
                if (!lrResolved.contains("(unmapped)")) lines.add("#${depth + 1} $lrResolved")
                if (nextFp == 0L || nextFp <= fp || nextFp - fp > 0x100000L) break
                fp = nextFp
                depth++
            }
            if (lines.isNotEmpty()) {
                SvcEventDb.get(appContext).dao().updateFpChain(evt.seq, lines.joinToString("\n"))
            }
            return lines.joinToString("\n")
        }

        fun show(manager: FragmentManager, evt: StatusParser.SvcEvent) {
            pendingEvents[evt.seq] = evt
            EventDetailDialog().apply {
                arguments = Bundle().apply { putLong(ARG_SEQ, evt.seq) }
            }.show(manager, "event_detail_${evt.seq}")
        }
    }
}
