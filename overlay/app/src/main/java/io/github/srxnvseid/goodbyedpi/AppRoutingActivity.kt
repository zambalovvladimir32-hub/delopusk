package io.github.srxnvseid.goodbyedpi

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

class AppRoutingActivity : AppCompatActivity() {
    private val selectedPackages = mutableSetOf<String>()
    private lateinit var countText: TextView
    private lateinit var listContainer: LinearLayout
    private lateinit var modeGroup: RadioGroup
    private var selectedMode: String = "INCLUDE"

    private val prefs by lazy {
        getSharedPreferences("nexus_routing", MODE_PRIVATE)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        selectedPackages.addAll(prefs.getStringSet("included_packages", emptySet()).orEmpty())
        selectedMode = prefs.getString("mode", "INCLUDE") ?: "INCLUDE"

        val backgroundColor = Color.rgb(7, 19, 13)
        val surface = Color.rgb(13, 30, 20)
        val accent = Color.rgb(183, 245, 107)
        val primary = Color.rgb(241, 247, 239)
        val secondary = Color.rgb(177, 193, 180)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(14), dp(20), dp(16))
            setBackgroundColor(backgroundColor)
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val back = TextView(this).apply {
            text = "‹"
            textSize = 34f
            setTextColor(primary)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(48))
            setOnClickListener { finish() }
        }
        val title = TextView(this).apply {
            text = "Маршрутизация"
            textSize = 22f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(primary)
            setPadding(dp(8), 0, 0, 0)
        }
        header.addView(back)
        header.addView(title)
        root.addView(header)

        val description = TextView(this).apply {
            text = "По умолчанию через VPN работает только KJ6 NEXUS. Отметь дополнительные приложения, которым тоже нужен туннель."
            textSize = 14f
            setTextColor(secondary)
            setLineSpacing(dp(3).toFloat(), 1f)
            setPadding(0, dp(10), 0, dp(14))
        }
        root.addView(description)

        val ownCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setColor(surface)
                setStroke(dp(1), Color.rgb(49, 91, 60))
            }
        }
        val ownIcon = ImageView(this).apply {
            setImageResource(R.mipmap.ic_launcher)
            layoutParams = LinearLayout.LayoutParams(dp(42), dp(42))
        }
        val ownText = TextView(this).apply {
            text = "KJ6 NEXUS\nСлужебный трафик приложения"
            textSize = 14f
            setTextColor(primary)
            setPadding(dp(12), 0, 0, 0)
        }
        ownCard.addView(ownIcon)
        ownCard.addView(ownText)
        root.addView(ownCard)

        val modeTitle = TextView(this).apply {
            text = "Режим VPN"
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(primary)
            setPadding(0, dp(18), 0, dp(6))
        }
        root.addView(modeTitle)

        modeGroup = RadioGroup(this).apply {
            orientation = RadioGroup.VERTICAL
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(surface)
            }
        }
        addMode("ALL", "Все приложения", "Весь трафик телефона идёт через VPN.")
        addMode("INCLUDE", "Только выбранные", "Через VPN идут только отмеченные приложения.")
        addMode("EXCLUDE", "Исключить выбранные", "Отмеченные приложения подключаются напрямую.")
        root.addView(modeGroup)

        countText = TextView(this).apply {
            textSize = 13f
            setTextColor(accent)
            setPadding(0, dp(18), 0, dp(10))
        }
        root.addView(countText)

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
        }
        listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        scroll.addView(listContainer)
        root.addView(
            scroll,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        )

        val footerNote = TextView(this).apply {
            text = "Режим «Только выбранные» включён по умолчанию: сам KJ6 NEXUS и отмеченные приложения идут через VPN. Остальные приложения подключаются напрямую."
            textSize = 12f
            setTextColor(secondary)
            setLineSpacing(dp(2).toFloat(), 1f)
            setPadding(0, dp(12), 0, dp(8))
        }
        root.addView(footerNote)

        val done = Button(this).apply {
            text = "Сохранить"
            textSize = 15f
            setTextColor(Color.rgb(16, 32, 15))
            backgroundTintList = android.content.res.ColorStateList.valueOf(accent)
            setOnClickListener { persistSelection(); finish() }
        }
        root.addView(
            done,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(50))
        )

        setContentView(root)
        populateApps(primary, secondary, surface, accent)
        updateCount()
        modeGroup.check(
            when (selectedMode) {
                "INCLUDE" -> 2
                "EXCLUDE" -> 3
                else -> 1
            }
        )
        modeGroup.setOnCheckedChangeListener { _, checkedId ->
            selectedMode = when (checkedId) {
                2 -> "INCLUDE"
                3 -> "EXCLUDE"
                else -> "ALL"
            }
            persistSelection()
            updateCount()
        }
    }

    private fun addMode(value: String, title: String, detail: String) {
        val id = when (value) {
            "INCLUDE" -> 2
            "EXCLUDE" -> 3
            else -> 1
        }
        val radio = RadioButton(this).apply {
            this.id = id
            text = title
            textSize = 14f
            setTextColor(Color.rgb(241, 247, 239))
            buttonTintList = android.content.res.ColorStateList.valueOf(Color.rgb(183, 245, 107))
            setPadding(0, dp(6), 0, dp(2))
        }
        val description = TextView(this).apply {
            this.text = detail
            textSize = 12f
            setTextColor(Color.rgb(177, 193, 180))
            setPadding(dp(32), 0, 0, dp(8))
        }
        modeGroup.addView(radio)
        modeGroup.addView(description)
    }

    private fun populateApps(primary: Int, secondary: Int, surface: Int, accent: Int) {
        val launchIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = packageManager.queryIntentActivities(launchIntent, 0)
            .mapNotNull { info ->
                val activity = info.activityInfo ?: return@mapNotNull null
                if (activity.packageName == packageName) return@mapNotNull null
                Triple(
                    activity.loadLabel(packageManager).toString(),
                    activity.packageName,
                    info.loadIcon(packageManager)
                )
            }
            .distinctBy { it.second }
            .sortedBy { it.first.lowercase() }

        if (apps.isEmpty()) {
            val empty = TextView(this).apply {
                text = "Не удалось получить список установленных приложений."
                setTextColor(secondary)
                textSize = 14f
                setPadding(dp(12), dp(20), dp(12), dp(20))
            }
            listContainer.addView(empty)
            return
        }

        apps.forEach { (label, packageName, icon) ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(8), dp(10), dp(8))
                background = GradientDrawable().apply {
                    cornerRadius = dp(12).toFloat()
                    setColor(surface)
                }
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    dp(62)
                ).apply { bottomMargin = dp(7) }
            }
            val image = ImageView(this).apply {
                setImageDrawable(icon)
                layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
            }
            val check = CheckBox(this).apply {
                text = label
                textSize = 14f
                setTextColor(primary)
                buttonTintList = android.content.res.ColorStateList.valueOf(accent)
                isChecked = selectedPackages.contains(packageName)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setOnCheckedChangeListener { _, checked ->
                    if (checked) selectedPackages.add(packageName)
                    else selectedPackages.remove(packageName)
                    persistSelection()
                    updateCount()
                }
            }
            row.addView(image)
            row.addView(check)
            row.setOnClickListener { check.isChecked = !check.isChecked }
            listContainer.addView(row)
        }
    }

    private fun persistSelection() {
        prefs.edit()
            .putString("mode", selectedMode)
            .putStringSet("included_packages", selectedPackages.toSet())
            .apply()
    }

    private fun updateCount() {
        val modeText = when (selectedMode) {
            "INCLUDE" -> "Только выбранные: "
            "EXCLUDE" -> "Исключено из VPN: "
            else -> "Режим: весь трафик"
        }
        countText.text = if (selectedMode == "ALL") {
            modeText
        } else {
            "$modeText${selectedPackages.size}"
        }
    }
}
