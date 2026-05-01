package com.svcmonitor.app

import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModelProvider

class MainActivity : AppCompatActivity() {
    private lateinit var vm: MainViewModel
    private val cPrimary = Color.parseColor("#1565C0")
    private val cText = Color.parseColor("#212121")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        vm = ViewModelProvider(this)[MainViewModel::class.java]
        vm.initDb(applicationContext)

        val containerId = View.generateViewId()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        root.addView(TextView(this).apply {
            text = "SVCMonitor v8.1"
            setTextColor(Color.WHITE)
            setBackgroundColor(cPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
        })

        val nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Color.WHITE)
        }
        root.addView(nav, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        root.addView(FrameLayout(this).apply { id = containerId }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            0,
            1f
        ))
        setContentView(root)

        val buttons = LinkedHashMap<String, Button>()
        fun select(tag: String, fragment: Fragment) {
            buttons.forEach { (buttonTag, button) ->
                val active = buttonTag == tag
                button.setBackgroundColor(if (active) cPrimary else Color.TRANSPARENT)
                button.setTextColor(if (active) Color.WHITE else cText)
            }
            supportFragmentManager.beginTransaction()
                .replace(containerId, fragment, tag)
                .commit()
        }

        listOf(
            "dashboard" to "监控",
            "events" to "事件"
        ).forEach { (tag, title) ->
            val button = Button(this).apply {
                text = title
                isAllCaps = false
                elevation = 0f
            }
            buttons[tag] = button
            nav.addView(button, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        buttons["dashboard"]?.setOnClickListener { select("dashboard", DashboardFragment()) }
        buttons["events"]?.setOnClickListener { select("events", EventsFragment()) }

        if (savedInstanceState == null) select("dashboard", DashboardFragment())
        vm.startPolling()
    }

    override fun onDestroy() {
        super.onDestroy()
        vm.stopPolling()
    }

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()
}
