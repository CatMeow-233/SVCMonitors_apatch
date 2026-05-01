package com.svcmonitor.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.*

import kotlinx.coroutines.runBlocking

/**
 * LogExporter v8.0 — Export events to CSV or JSON files.
 */
class LogExporter(private val ctx: Context) {

    private val dateFormat = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault())
    private val prefs = ctx.getSharedPreferences("svcmon_prefs", Context.MODE_PRIVATE)
    private val exportSymbolized = prefs.getBoolean("export_symbolized", true)
    private val exportFullStack = prefs.getBoolean("export_full_stack", false)

    private fun exportBtAddrs(ev: StatusParser.SvcEvent): List<Long> =
        if (exportFullStack) ev.bt.filter { it != 0L } else ev.bt.filter { it != 0L }.take(16)

    private fun exportDir(): File {
        val base = ctx.getExternalFilesDir(null) ?: ctx.filesDir
        return File(base, "SVCMonitor").apply { if (!exists()) mkdirs() }
    }

    fun exportCsv(events: List<StatusParser.SvcEvent>): File {
        val ts = dateFormat.format(Date())
        val file = File(exportDir(), "svc_events_$ts.csv")

        file.bufferedWriter().use { w ->
            w.write("seq,nr,name,pid,uid,comm,pc,pc_so,pc_module,pc_offset,caller,caller_so,caller_module,caller_offset,fp,sp,bt,bt_so,bt_modules,bt_offsets,clone_fn,clone_fn_so,clone_fn_module,clone_fn_offset,a0,a1,a2,a3,a4,a5,desc")
            w.newLine()
            for (ev in events) {
                val desc = ev.desc.replace("\"", "\"\"")
                val pc = if (exportSymbolized) runBlocking { Symbolizer.resolveEventAddress(ev, ev.pc) } else SymbolizedAddress(ev.pc, "", "", 0L)
                val caller = if (exportSymbolized) runBlocking { Symbolizer.resolveEventAddress(ev, ev.caller) } else SymbolizedAddress(ev.caller, "", "", 0L)
                val cloneFn = if (exportSymbolized && ev.cloneFn != 0L) runBlocking { Symbolizer.resolveEventAddress(ev, ev.cloneFn) } else SymbolizedAddress(ev.cloneFn, "", "", 0L)
                val btAddrs = exportBtAddrs(ev)
                val btSyms = if (exportSymbolized) runBlocking { btAddrs.map { Symbolizer.resolveEventAddress(ev, it) } } else emptyList()
                val bt = btAddrs.joinToString("|")
                val btSo = btSyms.joinToString("|") { it.resolved }
                val btModules = btSyms.joinToString("|") { it.module }
                val btOffsets = btSyms.joinToString("|") { if (it.offset != 0L) "0x${java.lang.Long.toHexString(it.offset)}" else "" }
                w.write("${ev.seq},${ev.nr},${ev.name},${ev.pid},${ev.uid},${ev.comm},")
                w.write("${ev.pc},\"${pc.resolved}\",\"${pc.module}\",\"0x${java.lang.Long.toHexString(pc.offset)}\",")
                w.write("${ev.caller},\"${caller.resolved}\",\"${caller.module}\",\"0x${java.lang.Long.toHexString(caller.offset)}\",")
                w.write("${ev.fp},${ev.sp},\"$bt\",\"$btSo\",\"$btModules\",\"$btOffsets\",")
                w.write("${ev.cloneFn},\"${cloneFn.resolved}\",\"${cloneFn.module}\",\"0x${java.lang.Long.toHexString(cloneFn.offset)}\",")
                w.write("${ev.a0},${ev.a1},${ev.a2},${ev.a3},${ev.a4},${ev.a5},")
                w.write("\"$desc\"")
                w.newLine()
            }
        }
        return file
    }

    fun exportJson(events: List<StatusParser.SvcEvent>): File {
        val ts = dateFormat.format(Date())
        val file = File(exportDir(), "svc_events_$ts.json")

        val arr = JSONArray()
        for (ev in events) {
            val pc = if (exportSymbolized) runBlocking { Symbolizer.resolveEventAddress(ev, ev.pc) } else SymbolizedAddress(ev.pc, "", "", 0L)
            val caller = if (exportSymbolized) runBlocking { Symbolizer.resolveEventAddress(ev, ev.caller) } else SymbolizedAddress(ev.caller, "", "", 0L)
            val cloneFn = if (exportSymbolized && ev.cloneFn != 0L) runBlocking { Symbolizer.resolveEventAddress(ev, ev.cloneFn) } else SymbolizedAddress(ev.cloneFn, "", "", 0L)
            val btAddrs = exportBtAddrs(ev)
            val btSyms = if (exportSymbolized) runBlocking { btAddrs.map { Symbolizer.resolveEventAddress(ev, it) } } else emptyList()
            arr.put(JSONObject().apply {
                put("seq", ev.seq)
                put("nr", ev.nr)
                put("name", ev.name)
                put("pid", ev.pid)
                put("uid", ev.uid)
                put("comm", ev.comm)
                put("pc", ev.pc)
                put("pc_so", pc.resolved)
                put("pc_module", pc.module)
                put("pc_offset", pc.offset)
                put("caller", ev.caller)
                put("caller_so", caller.resolved)
                put("caller_module", caller.module)
                put("caller_offset", caller.offset)
                put("fp", ev.fp)
                put("sp", ev.sp)
                put("bt", JSONArray(btAddrs))
                put("bt_so", JSONArray(btSyms.map { it.resolved }))
                put("bt_modules", JSONArray(btSyms.map { it.module }))
                put("bt_offsets", JSONArray(btSyms.map { it.offset }))
                put("clone_fn", ev.cloneFn)
                put("clone_fn_so", cloneFn.resolved)
                put("clone_fn_module", cloneFn.module)
                put("clone_fn_offset", cloneFn.offset)
                put("a0", ev.a0)
                put("a1", ev.a1)
                put("a2", ev.a2)
                put("a3", ev.a3)
                put("a4", ev.a4)
                put("a5", ev.a5)
                put("desc", ev.desc)
            })
        }

        file.writeText(arr.toString(2))
        return file
    }
}
