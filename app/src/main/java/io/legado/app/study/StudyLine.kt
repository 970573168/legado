package io.legado.app.study

import android.annotation.SuppressLint
import android.graphics.Color
import android.text.Spannable
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.UnderlineSpan
import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.TextView
import study.English
import study.ReadingText
import kotlin.math.abs

internal class StudyLine(val view: TextView, val raw: String) {
    private val words = English.words(raw)
    private val red = ForegroundColorSpan(Color.rgb(255, 36, 48))
    private val underline = UnderlineSpan()
    private val selected = BackgroundColorSpan(0x55FF5252)
    init { view.setText(raw, TextView.BufferType.SPANNABLE) }
    private val buffer get() = view.text as? Spannable
    fun clear() {
        buffer?.apply { removeSpan(red); removeSpan(underline); removeSpan(selected) }
    }
    fun mark(start: Int, end: Int, drag: Boolean = false) {
        clear()
        if (start !in raw.indices || end !in (start + 1)..raw.length) return
        buffer?.apply {
            setSpan(if (drag) selected else red, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (!drag) setSpan(underline, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }
    fun initial(at: Int) {
        val w = ReadingText.hit(words, at)
        if (w != null) mark(w.start, w.end)
        else if (at in raw.indices) mark(at, raw.offsetByCodePoints(at, 1))
    }
    // In selection mode Android owns long press and both selection handles.
    fun handles(lookup: (String) -> Unit) {
        view.setTextIsSelectable(true)
        view.highlightColor = 0x55FF5252
        view.customSelectionActionModeCallback = object : ActionMode.Callback {
            override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
                menu.add(Menu.NONE, android.view.View.generateViewId(), 0, "有道查词").apply {
                    setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
                    setOnMenuItemClickListener {
                        val a = minOf(view.selectionStart, view.selectionEnd)
                        val b = maxOf(view.selectionStart, view.selectionEnd)
                        if (a >= 0 && b > a && b <= raw.length) {
                            val term = raw.substring(a, b).trim()
                            mode.finish()
                            if (term.isNotEmpty()) lookup(term)
                        }
                        true
                    }
                }
                return true
            }
            override fun onPrepareActionMode(mode: ActionMode, menu: Menu) = false
            override fun onActionItemClicked(mode: ActionMode, item: MenuItem) = false
            override fun onDestroyActionMode(mode: ActionMode) {}
        }
    }
    @SuppressLint("ClickableViewAccessibility")
    fun gestures(pause: () -> Unit, lookup: (String) -> Unit, seek: (Int) -> Unit) {
        val slop = ViewConfiguration.get(view.context).scaledTouchSlop
        var x = 0f
        var y = 0f
        var anchor = -1
        var dragging = false
        var cancelled = true
        var selection: English.Span? = null
        val longPress = Runnable {
            if (!cancelled && !dragging && anchor >= 0 && view.isAttachedToWindow) {
                cancelled = true
                view.performLongClick()
            }
        }
        view.setOnClickListener {
            val word = ReadingText.hit(words, anchor)
            if (word != null) lookup(word.text(raw))
        }
        view.setOnLongClickListener {
            seek(ReadingText.hit(words, anchor)?.start ?: 0)
            true
        }
        view.setOnTouchListener { _, event ->
            fun cancel() {
                view.removeCallbacks(longPress)
                if (dragging) {
                    view.parent?.requestDisallowInterceptTouchEvent(false)
                    clear()
                }
                cancelled = true
                dragging = false
            }
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    x = event.x
                    y = event.y
                    dragging = false
                    selection = null
                    val layout = view.layout ?: return@setOnTouchListener false
                    val line = layout.getLineForVertical((y - view.totalPaddingTop).toInt())
                    val local = x - view.totalPaddingLeft
                    anchor = if (local >= layout.getLineLeft(line) && local <= layout.getLineRight(line))
                        view.getOffsetForPosition(x, y) else -1
                    cancelled = anchor < 0
                    if (!cancelled) view.postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
                }
                MotionEvent.ACTION_MOVE -> if (!cancelled) {
                    val dx = abs(event.x - x)
                    val dy = abs(event.y - y)
                    if (!dragging && maxOf(dx, dy) > slop) {
                        view.removeCallbacks(longPress)
                        if (dx > dy && ReadingText.hit(words, anchor) != null) {
                            dragging = true
                            view.parent?.requestDisallowInterceptTouchEvent(true)
                            pause()
                        } else cancel()
                    }
                    if (dragging) {
                        selection = ReadingText.selection(words, anchor, view.getOffsetForPosition(event.x, event.y))
                        selection?.let { mark(it.start, it.end, true) }
                    }
                }
                MotionEvent.ACTION_UP -> {
                    val tap = !cancelled && !dragging
                    val phrase = if (dragging) selection?.text(raw) else null
                    cancel()
                    if (tap) view.performClick()
                    else if (phrase != null) lookup(phrase)
                }
                MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> cancel()
            }
            true
        }
    }
}
