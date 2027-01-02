package io.legado.app.study

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipboardManager
import android.text.InputFilter
import android.view.Gravity
import android.view.WindowManager
import android.widget.*
import kotlin.math.roundToInt

/** The clipboard is read only after the user taps Paste. Keep draft text out of Bundles. */
internal class PasteEditor(
    private val host: Activity,
    initial: Draft,
    private val save: (Draft) -> Unit
) {
    data class Draft(val title: String = "", val source: String = "", val readNow: Boolean = false)

    private val inset = (20 * host.resources.displayMetrics.density).roundToInt()
    private val name = EditText(host).apply {
        hint = "标题（留空自动取首行）"
        setSingleLine(true)
        filters = arrayOf(InputFilter.LengthFilter(100))
        setText(initial.title)
        textSize = 16f
    }
    private val input = EditText(host).apply {
        hint = "粘贴英文文章、词组或中英对照内容"
        contentDescription = "学习原文"
        gravity = Gravity.TOP or Gravity.START
        setSingleLine(false)
        minLines = 5
        maxLines = 12
        isVerticalScrollBarEnabled = true
        setText(initial.source)
        textSize = 17f
    }
    private val play = CheckBox(host).apply {
        text = "锁定后立即朗读"
        isChecked = initial.readNow
    }
    private val body = LinearLayout(host).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(inset, inset / 3, inset, 0)
        addView(name, -1, -2)
        addView(input, LinearLayout.LayoutParams(-1, -2, 1f))
        addView(play)
    }
    private val dialog = AlertDialog.Builder(host)
        .setTitle(if (initial.source.isEmpty()) "粘贴学习" else "编辑原文")
        .setView(body)
        .setPositiveButton("锁定学习", null)
        .setNeutralButton("粘贴", null)
        .setNegativeButton("取消", null)
        .create()

    fun snapshot() = Draft(name.text.toString().trim(), input.text.toString(), play.isChecked)

    private fun paste() {
        val clip = host.getSystemService(ClipboardManager::class.java)?.primaryClip
        val copied = clip?.let { c ->
            (0 until c.itemCount).mapNotNull { c.getItemAt(it).text?.toString() }.joinToString("\n")
        }
        if (copied.isNullOrBlank()) {
            Toast.makeText(host, "剪贴板里没有文字，也可以直接输入", Toast.LENGTH_SHORT).show()
            return
        }
        val start = input.selectionStart.takeIf { input.hasFocus() && it >= 0 } ?: input.length()
        val end = input.selectionEnd.takeIf { input.hasFocus() && it >= 0 } ?: start
        input.requestFocus()
        input.text.replace(minOf(start, end), maxOf(start, end), copied)
        input.setSelection(minOf(start, end) + copied.length)
    }

    fun show(onDismiss: () -> Unit) {
        dialog.setOnDismissListener { onDismiss() }
        dialog.setCanceledOnTouchOutside(false)
        dialog.show()
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
            WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        input.requestFocus()
        input.setSelection(input.length())
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener { paste() }
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val draft = snapshot()
            when {
                draft.source.isBlank() -> input.error = "请先粘贴或输入文字"
                draft.source.length > 500_000 -> input.error = "请将超过 50 万字符的文本分成几篇"
                else -> { saving(true); save(draft) }
            }
        }
    }
    fun saving(value: Boolean) {
        dialog.setCancelable(!value)
        listOf(name, input, play, dialog.getButton(AlertDialog.BUTTON_POSITIVE),
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE), dialog.getButton(AlertDialog.BUTTON_NEUTRAL))
            .forEach { it.isEnabled = !value }
    }
    fun close() = dialog.dismiss()
}
