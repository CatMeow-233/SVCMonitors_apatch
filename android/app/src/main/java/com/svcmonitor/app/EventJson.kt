package com.svcmonitor.app

import com.svcmonitor.app.db.SvcEventEntity
import org.json.JSONArray
import org.json.JSONObject

fun entityToJsonLine(e: SvcEventEntity): String {
    val obj = JSONObject().apply {
        put("seq", e.seq)
        put("nr", e.nr)
        put("name", e.name)
        put("tgid", e.tgid)
        put("pid", e.pid)
        put("uid", e.uid)
        put("comm", e.comm)
        put("pc", e.pc)
        put("caller", e.caller)
        put("fp", e.fp)
        put("sp", e.sp)
        put("bt", if (e.bt.isBlank()) JSONArray() else JSONArray(e.bt.split("|").mapNotNull { it.toLongOrNull(16) }))
        put("clone_fn", e.cloneFn)
        put("ret", e.ret)
        put("a0", e.a0); put("a1", e.a1); put("a2", e.a2)
        put("a3", e.a3); put("a4", e.a4); put("a5", e.a5)
        put("desc", e.desc)
        if (e.fpChain.isNotBlank()) put("fp_chain", e.fpChain)
    }
    return obj.toString() + "\n"
}

fun eventToJsonLine(e: StatusParser.SvcEvent, fpChain: String?): String {
    val obj = JSONObject().apply {
        put("seq", e.seq)
        put("nr", e.nr)
        put("name", e.name)
        put("tgid", e.tgid)
        put("pid", e.pid)
        put("uid", e.uid)
        put("comm", e.comm)
        put("pc", e.pc)
        put("caller", e.caller)
        put("fp", e.fp)
        put("sp", e.sp)
        put("bt", JSONArray(e.bt))
        put("clone_fn", e.cloneFn)
        put("ret", e.ret)
        put("a0", e.a0); put("a1", e.a1); put("a2", e.a2)
        put("a3", e.a3); put("a4", e.a4); put("a5", e.a5)
        put("desc", e.desc)
        if (!fpChain.isNullOrBlank()) put("fp_chain", fpChain)
    }
    return obj.toString() + "\n"
}

fun eventToJsonObject(e: StatusParser.SvcEvent, fpChain: String?): JSONObject {
    return JSONObject().apply {
        put("seq", e.seq)
        put("nr", e.nr)
        put("name", e.name)
        put("tgid", e.tgid)
        put("pid", e.pid)
        put("uid", e.uid)
        put("comm", e.comm)
        put("pc", e.pc)
        put("caller", e.caller)
        put("fp", e.fp)
        put("sp", e.sp)
        put("bt", JSONArray(e.bt))
        put("clone_fn", e.cloneFn)
        put("ret", e.ret)
        put("a0", e.a0); put("a1", e.a1); put("a2", e.a2)
        put("a3", e.a3); put("a4", e.a4); put("a5", e.a5)
        put("desc", e.desc)
        if (!fpChain.isNullOrBlank()) put("fp_chain", fpChain)
    }
}
