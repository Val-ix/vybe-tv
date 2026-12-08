package io.github.valix.vybe

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout

class MainActivity : Activity() {
    private val stack = ArrayList<CanvasScreen>()
    private lateinit var frame: FrameLayout
    val top get() = stack.lastOrNull()
    lateinit var main: MainScreen

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        frame = FrameLayout(this)
        setContentView(frame)
        immersive()
        if (Opt.background == 2) window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.BLACK))
        else if (Kit.STYLE != 0) window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Kit.BG))
        Music.act = this
        Img.onReady = { top?.invalidate() }
        main = MainScreen(this)
        push(main)
        // The phone remote starts a moment later: nobody uses it in the first second, and it costs 15-40 ms at start.
        if (Plex.base.isNotEmpty()) { Find.upgrade { main.restart() }; Conn.refresh(); App.ui.postDelayed({ if (!isFinishing) Companion.start(this) }, 2000) }
        if (Plex.base.isEmpty()) push(SetupScreen(this))
        else if (intent?.data == null) Who.atOpen(this)
        link(intent)
        // A crash last time? Say so once. Then, at most once a day, look for a newer version.
        App.ui.postDelayed({
            if (Logs.newCrash()) top?.say("Vybe closed unexpectedly last time. Settings, View logs has the details.")
            else top?.let { Update.daily(it) }
        }, 4000)
    }

    override fun onNewIntent(i: Intent) { super.onNewIntent(i); link(i) }

    /** vybe://play/<id> or vybe://open/<id>, so Home Assistant or adb can start a title; vybe://lib/<library number> opens a library. */
    private fun link(i: Intent?) {
        val u = i?.data ?: return
        i.data = null
        val id = u.lastPathSegment ?: return
        if (u.scheme != "vybe" || !id.all { it.isDigit() }) return
        if (u.host == "lib") { while (stack.size > 1) pop(); main.openLib(id); return }
        Plex.load(Plex.full(id)) { p ->
            val x = p.items.firstOrNull() ?: return@load
            while (stack.size > 1) pop()
            if (u.host == "play") playAny(x) else open(x)
        }
    }

    /** Play a title chosen on a phone, from [offset] ms. */
    fun playRemote(id: String, offset: Long) {
        Plex.load(Plex.full(id)) { p ->
            val x = p.items.firstOrNull() ?: return@load
            while (stack.size > 1) pop()
            x.viewOffset = offset
            if (x.playable) play(x, offset > 0) else open(x)
        }
    }

    fun push(s: CanvasScreen) {
        top?.let { it.onHide(); frame.removeView(it.root) }
        stack.add(s)
        frame.addView(s.root, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        s.onShow()
    }

    fun pop() {
        if (stack.size <= 1) { moveTaskToBack(true); return }
        val s = stack.removeAt(stack.size - 1)
        s.onHide(); frame.removeView(s.root); s.destroy()
        val t = stack.last()
        frame.addView(t.root, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        t.onShow()
    }

    /** Closes everything above the main screen and shows Home. */
    fun home() {
        if (stack.size <= 1) return
        val s = stack.removeAt(stack.size - 1)
        s.onHide(); frame.removeView(s.root); s.destroy()
        while (stack.size > 1) stack.removeAt(stack.size - 1).destroy()
        main.home()
        frame.addView(main.root, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        main.onShow()
    }

    /** Something was just marked as seen: let whatever is showing catch up. */
    fun freshen() { val t = top; if (t === main) main.freshen() else if (t is DetailScreen || t is GridScreen) t.onShow() }

    fun replace(s: CanvasScreen) {
        val o = stack.removeAt(stack.size - 1)
        o.onHide(); frame.removeView(o.root); o.destroy()
        stack.add(s)
        frame.addView(s.root, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        s.onShow()
    }

    /** OK on any card. */
    fun open(i: Item) {
        when (i.type) {
            "artist" -> push(ArtistScreen(this, i))
            "album" -> push(TracksScreen(this, i))
            "track" -> top?.let { Music.load(it, if (i.parentId.isEmpty()) Music.leaves(i) else "/library/metadata/${i.parentId}/children?${Plex.MEDIA}", from = i.id) }
            "photo" -> if (i.isFolder) push(PicsScreen(this, i.title, "/library/metadata/${i.id}/children?${Plex.MEDIA}", "/library/metadata/${i.id}/allLeaves?${Plex.MEDIA}"))
                else photos("/library/metadata/${i.id}?${Plex.MEDIA}", i.id)
            "playlist" -> if (i.subtype == "audio") push(TracksScreen(this, i)) else "/playlists/${i.id}/items?${Plex.LITER}".let { push(GridScreen(this, i.title, it, it)) }
            "collection" -> push(GridScreen(this, i.title, "/library/collections/${i.id}/children?${Plex.LITER}"))
            "season" -> { val s = Item(); s.id = i.parentId; s.type = "show"; s.title = i.parentTitle; s.thumb = i.parentThumb; s.art = i.art; push(DetailScreen(this, s, i.id)) }
            else -> push(DetailScreen(this, i))
        }
    }

    fun photos(path: String, from: String = "", show: Boolean = false, shuffle: Boolean = false) { push(PhotoScreen(this, path, from, show, shuffle)) }
    /** Pictures already loaded, starting at [at]; [more] fetches the next lot when the end is reached. */
    fun photoList(l: List<Item>, at: Int, show: Boolean = false, shuffle: Boolean = false, more: (((List<Item>) -> Unit) -> Unit)? = null) { push(PhotoScreen(this, "", "", show, shuffle, l, at, more)) }
    fun album(t: Item) { val x = Item(); x.id = t.parentId; x.type = "album"; x.title = t.parentTitle; x.parentTitle = t.grandTitle; x.parentId = t.grandId; x.thumb = t.parentThumb.ifEmpty { t.thumb }; x.art = t.art; push(TracksScreen(this, x)) }
    fun artist(t: Item) { val x = Item(); x.type = "artist"; x.art = t.art; if (t.type == "album") { x.id = t.parentId; x.title = t.parentTitle; x.thumb = t.parentThumb } else { x.id = t.grandId; x.title = t.grandTitle; x.thumb = t.grandThumb }; push(ArtistScreen(this, x)) }

    /** The screen stays on for music and slideshows. */
    fun awake() {
        val t = top
        val on = t is PlayerScreen || Music.playing || t is PhotoScreen && t.running
        if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        rest()
    }
    /** Music playing and nobody pressing anything: go to the screen that dims itself. */
    private val idle = Runnable { val t = top; if (Music.playing && t !is PlayerScreen && t !is PhotoScreen && t !is NowPlayingScreen) push(NowPlayingScreen(this)) }
    private fun rest() { App.ui.removeCallbacks(idle); if (Music.playing) App.ui.postDelayed(idle, 180000) }

    fun play(i: Item, resume: Boolean = true, media: Int = 0) { push(PlayerScreen(this, i, resume, media, 0)) }
    /** An episode's show page, on its season, with the episode highlighted. */
    fun openEpisode(e: Item) {
        if (!e.isEpisode || e.grandId.isEmpty()) { open(e); return }
        val s = Item(); s.id = e.grandId; s.type = "show"; s.title = e.grandTitle; s.thumb = e.grandThumb; s.art = e.grandArt
        push(DetailScreen(this, s, e.parentId, wantEp = e.id))
    }
    /** Part-watched: ask whether to carry on or start again */
    fun playAsk(i: Item, media: Int = 0) {
        val s = top
        if (i.viewOffset < 30000 || s == null) { play(i, true, media); return }
        val t = if (i.isEpisode) "${i.grandTitle}\tS${i.parentIndex} · E${i.index}" else i.title
        s.openMenu(t, listOf("Resume from ${Kit.clock(i.viewOffset)}", "Start from the beginning"), 0) { x -> play(i, x == 0, media) }
    }
    fun trailer(i: Item) { push(PlayerScreen(this, i, false, 0, 0, null, true)) }

    /** Plays through a playlist or a whole show. */
    fun playList(path: String, shuffle: Boolean = false, carryOn: Boolean = false, from: String = "", s: CanvasScreen) {
        s.say(if (shuffle) "Shuffling…" else "Starting…")
        Plex.load(path, { s.say("Can't reach Plex") }) { p ->
            if (top !== s) return@load
            var l = p.items.filter { it.playable }
            if (shuffle) l = l.shuffled()
            if (l.isEmpty()) { s.say("Nothing to play"); return@load }
            val at = when { from.isNotEmpty() -> l.indexOfFirst { it.id == from }; carryOn -> l.indexOfFirst { !it.watched }; else -> 0 }.coerceAtLeast(0)
            push(PlayerScreen(this, l[at], !shuffle && (carryOn || from.isNotEmpty()), 0, 0, Queue(l.map { it.id }, at)))
        }
    }

    /** Opens the page of something picked at random. */
    fun roll(path: String) {
        val from = top
        Plex.load("$path&X-Plex-Container-Start=0&X-Plex-Container-Size=1", { top?.say("Can't reach Plex") }) { p ->
            val i = p.items.firstOrNull()
            if (top !== from) return@load
            if (i == null) { top?.say("Nothing unseen here"); return@load }
            val d = DetailScreen(this, i, "", { roll(path) })
            if (from is DetailScreen) replace(d) else push(d)
        }
    }

    /** ☰ on any card. [gone] is set on Continue watching. */
    fun quick(s: CanvasScreen, i: Item, gone: (() -> Unit)?, more: List<Pair<String, () -> Unit>> = emptyList(), changed: () -> Unit) {
        val l = ArrayList<Pair<String, () -> Unit>>()
        if (i.isMusic) {
            if (i.type != "track") l.add("Open" to { open(i) })
            l.add("Play" to { Music.load(s, Music.leaves(i)) })
            if (i.type != "track") l.add("Shuffle" to { Music.shuffle(s, i) })
            l.add("Add to the queue" to { Music.load(s, Music.leaves(i), false, true) })
            if (i.type == "track" && i.parentId.isNotEmpty() && s !is TracksScreen) l.add("Go to album" to { album(i) })
            if ((i.type == "track" && i.grandId.isNotEmpty() || i.type == "album" && i.parentId.isNotEmpty()) && s !is ArtistScreen) l.add("Go to artist" to { artist(i) })
            val aid = when (i.type) { "artist" -> i.id; "album" -> i.parentId; "track" -> i.grandId; else -> "" }
            if (aid.isNotEmpty()) l.add("Artist radio" to { Music.artistRadio(s, aid, if (i.type == "artist") i.title else i.artist) })
            if (i.type == "track") {
                l.add((if (Music.loved(i)) "Unlove this song" else "Love this song") to { val on = !Music.loved(i); Music.love(i, on); s.say(if (on) "Loved" else "No longer loved") })
                l.add("Songs that sound like this" to { Music.trackRadio(s, i) })
                val n = Music.now
                if (n != null && n.id != i.id) l.add("Sonic adventure from what's playing to here" to { Music.adventure(s, n, i) })
            }
            l.addAll(more); s.openMenu(i.line1, l.map { it.first }, 0) { l[it].second() }; return
        }
        if (i.isFolder) {
            val p = "/library/metadata/${i.id}/allLeaves?${Plex.MEDIA}"
            l.add("Open" to { open(i) }); l.add("Slideshow" to { photos(p, "", true) }); l.add("Slideshow, mixed up" to { photos(p, "", true, true) })
            l.addAll(more); s.openMenu(i.line1, l.map { it.first }, 0) { l[it].second() }; return
        }
        l.add("Open page" to { open(i) })
        if (!i.playable && !i.isShow) { if (more.isEmpty()) { open(i); return }; l.addAll(more); s.openMenu(i.line1, l.map { it.first }, 0) { l[it].second() }; return }
        if (gone != null) l.add("Remove from Continue watching" to { Plex.dropContinue(i.id); gone(); s.say("Removed"); App.ui.postDelayed({ changed() }, 800); Unit })
        val lid = if (i.isEpisode) i.grandId else i.id
        if (lid.isNotEmpty() && i.type != "clip") l.add((if (lid in MyList) "Take off My list" else "Add to My list") to { s.say(if (MyList.toggle(lid)) "Added to My list" else "Taken off My list"); changed() })
        l.add((if (i.watched) "Mark not seen" else "Mark as seen") to {
            val w = !i.watched
            Plex.setWatched(i.id, w)
            if (i.isShow) i.viewedLeafCount = if (w) i.leafCount else 0 else { i.viewCount = if (w) 1 else 0; i.viewOffset = 0 }
            App.ui.postDelayed({ changed() }, 800); Unit
        })
        if (i.isShow) l.add("Shuffle episodes" to { playList("/library/metadata/${i.id}/allLeaves?${Plex.LITER}", shuffle = true, s = s) })
        if (i.isEpisode && i.grandId.isNotEmpty()) l.add("Shuffle the show" to { playList("/library/metadata/${i.grandId}/allLeaves?${Plex.LITER}", shuffle = true, s = s) })
        l.addAll(more)
        s.openMenu(i.line1, l.map { it.first }, 0) { l[it].second() }
    }

    /** Play button on any card: films and episodes start at once, shows continue where you were. */
    fun playAny(i: Item) {
        if (i.playable) { playAsk(i); return }
        if (i.isMusic) { top?.let { Music.load(it, Music.leaves(i)) }; return }
        if (i.isFolder) { photos("/library/metadata/${i.id}/allLeaves?${Plex.MEDIA}", "", true); return }
        if (!i.isShow) { open(i); return }
        Plex.load(Plex.full(i.id), { open(i) }) { p ->
            val ep = p.items.firstOrNull()?.onDeck
            if (ep != null) playAsk(ep) else open(i)
        }
    }

    /** A remote key press from somewhere else (mouse clicks, the scroll wheel): down then up, through the usual path. */
    /** Phones: typing with the phone's own keyboard into a hidden text box; [change] gets the text as it changes. */
    private var typing: android.widget.EditText? = null
    fun type(start: String, change: (String) -> Unit) {
        val e = typing ?: android.widget.EditText(this).also { ed ->
            // hidden: Vybe draws its own search box, so no system cursor, handles or text menu (some phones draw those even at alpha 0)
            ed.alpha = 0f; ed.isCursorVisible = false; ed.isLongClickable = false; ed.background = null; ed.isFocusable = true; ed.isFocusableInTouchMode = true
            ed.customSelectionActionModeCallback = object : android.view.ActionMode.Callback {
                override fun onCreateActionMode(m: android.view.ActionMode?, menu: android.view.Menu?) = false
                override fun onPrepareActionMode(m: android.view.ActionMode?, menu: android.view.Menu?) = false
                override fun onActionItemClicked(m: android.view.ActionMode?, i: android.view.MenuItem?) = false
                override fun onDestroyActionMode(m: android.view.ActionMode?) {}
            }
            ed.translationX = -10f; ed.isSingleLine = true; ed.imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH or android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI
            frame.addView(ed, FrameLayout.LayoutParams(1, 1)); typing = ed
        }
        (e.tag as? android.text.TextWatcher)?.let { e.removeTextChangedListener(it) }
        e.setText(start); e.setSelection(start.length)
        val w = object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) { change(s?.toString() ?: "") }
        }
        e.addTextChangedListener(w); e.tag = w
        e.setOnEditorActionListener { _, _, _ -> stopTyping(); true }
        e.requestFocus()
        (getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).showSoftInput(e, 0)
    }
    fun stopTyping() {
        val e = typing ?: return
        (getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).hideSoftInputFromWindow(e.windowToken, 0)
        e.clearFocus(); top?.requestFocus()
    }

    fun press(code: Int) {
        val t = android.os.SystemClock.uptimeMillis()
        dispatchKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0))
        dispatchKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_UP, code, 0))
    }

    // Mouse and touch: a quick click picks what's under it; the wheel moves like the arrow keys.
    private var downAt = 0L; private var downX = 0f; private var downY = 0f
    private var stepX = 0f; private var stepY = 0f; private var axis = 0; private var held = false; private var holdX = 0f; private var holdY = 0f
    /** Touch: 1 = the page follows the finger itself, 2 = it doesn't, so the highlight steps instead. */
    private var scrolls = 0; private var lastX = 0f; private var lastY = 0f; private var vt: android.view.VelocityTracker? = null
    private val slop by lazy { android.view.ViewConfiguration.get(this).scaledTouchSlop.toFloat() * 1.5f }
    /** Long press = ☰ (options) on whatever is under the finger. */
    private val hold = Runnable { val t = top ?: return@Runnable; held = true; t.focusAt(holdX, holdY); press(KeyEvent.KEYCODE_MENU) }

    /** Phones and tablets: hide the status and navigation bars (swipe from the edge brings them back). */
    private fun immersive() {
        if (!App.touch) return
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            // The newer way: the old flags made some phones (Xiaomi) swallow the first tap after opening.
            // Phones held upright keep their status bar (clock, battery) like other phone apps; films and sideways use the whole screen.
            val upright = App.phone && resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT
            window.setDecorFitsSystemWindows(upright)
            window.insetsController?.let { ic ->
                if (upright) ic.show(android.view.WindowInsets.Type.statusBars()) else ic.hide(android.view.WindowInsets.Type.statusBars())
                ic.hide(android.view.WindowInsets.Type.navigationBars())
                ic.systemBarsBehavior = android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
            window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES }
            return
        }
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = (android.view.View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or android.view.View.SYSTEM_UI_FLAG_FULLSCREEN or
            android.view.View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or android.view.View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            android.view.View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or android.view.View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN)
        if (android.os.Build.VERSION.SDK_INT >= 28) window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES }
    }
    override fun onWindowFocusChanged(f: Boolean) { super.onWindowFocusChanged(f); if (f) immersive() }
    override fun onConfigurationChanged(n: android.content.res.Configuration) { super.onConfigurationChanged(n); immersive() }
    private val at = IntArray(2)
    /** Touch positions come relative to the window; the page may sit lower (under the phone's status bar), so shift them onto it. */
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        val t = top ?: return super.dispatchTouchEvent(ev)
        t.root.getLocationInWindow(at)
        val dx = at[0].toFloat(); val dy = at[1].toFloat()
        ev.offsetLocation(-dx, -dy)
        try { return touch(t, ev) } finally { ev.offsetLocation(dx, dy) }
    }
    /** Two fingers: pinch to zoom where a page can (the photo viewer). */
    private var pinching = false; private var lastTapAt = 0L; private var lastTapX = 0f; private var lastTapY = 0f
    private val scaler by lazy {
        android.view.ScaleGestureDetector(this, object : android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(d: android.view.ScaleGestureDetector): Boolean { pinching = true; App.ui.removeCallbacks(hold); return true }
            override fun onScale(d: android.view.ScaleGestureDetector): Boolean { val t = top ?: return false; if (t.pinch(d.scaleFactor, t.units(d.focusX), t.units(d.focusY))) t.invalidate(); return true }
        })
    }
    private fun touch(t: CanvasScreen, ev: MotionEvent): Boolean {
        if (App.touch) scaler.onTouchEvent(ev)
        if (pinching || ev.pointerCount > 1) {
            // a pinch is never also a tap, a hold or a swipe
            axis = 3; App.ui.removeCallbacks(hold)
            if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) { pinching = false; vt?.recycle(); vt = null }
            return true
        }
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downAt = ev.eventTime; downX = ev.x; downY = ev.y; stepX = ev.x; stepY = ev.y; axis = 0; held = false
                scrolls = 0; lastX = ev.x; lastY = ev.y; vt?.recycle(); vt = android.view.VelocityTracker.obtain(); vt?.addMovement(ev)
                App.ui.removeCallbacks(hold)
                if (App.touch) { holdX = ev.x; holdY = ev.y; App.ui.postDelayed(hold, 550) }
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = ev.x - downX; val dy = ev.y - downY
                vt?.addMovement(ev)
                if (axis == 0 && (kotlin.math.abs(dx) > slop || kotlin.math.abs(dy) > slop)) { axis = if (kotlin.math.abs(dy) >= kotlin.math.abs(dx)) 2 else 1; App.ui.removeCallbacks(hold); lastX = downX; lastY = downY }
                if (axis != 0 && scrolls != 2) {
                    // Pages that can scroll follow the finger exactly.
                    val free = t.freeDrag
                    val mx = if (axis == 1 || free) t.units(ev.x - lastX) else 0f; val my = if (axis == 2 || free) t.units(ev.y - lastY) else 0f
                    lastX = ev.x; lastY = ev.y
                    if (t.drag(mx, my, t.units(downX), t.units(downY))) { scrolls = 1; t.invalidate(); return true }
                    if (scrolls == 1) return true
                    scrolls = 2
                }
                // Otherwise dragging moves the highlight one step per card or row, as the content would follow the finger.
                val step = frame.width / Kit.W * (if (axis == 2) (if (Kit.portrait) 420f else 120f) else (if (Kit.portrait) Kit.PW + 24f else 150f))
                if (axis == 2) while (kotlin.math.abs(ev.y - stepY) > step) { val up = ev.y > stepY; press(if (up) KeyEvent.KEYCODE_DPAD_UP else KeyEvent.KEYCODE_DPAD_DOWN); stepY += if (up) step else -step }
                if (axis == 1) while (kotlin.math.abs(ev.x - stepX) > step) { val l = ev.x > stepX; press(if (l) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT); stepX += if (l) step else -step }
            }
            MotionEvent.ACTION_UP -> {
                App.ui.removeCallbacks(hold)
                if (scrolls == 1) vt?.let { v -> v.addMovement(ev); v.computeCurrentVelocity(1000); t.fling(t.units(v.xVelocity) * (if (axis == 1) 1 else 0), t.units(v.yVelocity) * (if (axis == 2) 1 else 0), t.units(downX), t.units(downY)); t.invalidate() }
                vt?.recycle(); vt = null
                if (!held && axis == 0 && ev.eventTime - downAt < 700 && kotlin.math.abs(ev.x - downX) < 40 && kotlin.math.abs(ev.y - downY) < 40) {
                    val dbl = ev.eventTime - lastTapAt < 320 && kotlin.math.abs(ev.x - lastTapX) < 80 && kotlin.math.abs(ev.y - lastTapY) < 80
                    lastTapAt = if (dbl) 0L else ev.eventTime; lastTapX = ev.x; lastTapY = ev.y
                    if (!(dbl && t.doubleTap(t.units(ev.x), t.units(ev.y)))) t.click(ev.x, ev.y)
                }
            }
            MotionEvent.ACTION_CANCEL -> App.ui.removeCallbacks(hold)
        }
        return true
    }
    override fun dispatchGenericMotionEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_SCROLL) {
            val v = ev.getAxisValue(MotionEvent.AXIS_VSCROLL); val h = ev.getAxisValue(MotionEvent.AXIS_HSCROLL)
            when {
                v > 0 -> press(KeyEvent.KEYCODE_DPAD_UP); v < 0 -> press(KeyEvent.KEYCODE_DPAD_DOWN)
                h > 0 -> press(KeyEvent.KEYCODE_DPAD_RIGHT); h < 0 -> press(KeyEvent.KEYCODE_DPAD_LEFT)
            }
            return true
        }
        return super.dispatchGenericMotionEvent(ev)
    }

    override fun dispatchKeyEvent(ev: KeyEvent): Boolean {
        val k = ev.keyCode
        if (k == KeyEvent.KEYCODE_VOLUME_UP || k == KeyEvent.KEYCODE_VOLUME_DOWN || k == KeyEvent.KEYCODE_VOLUME_MUTE) return super.dispatchKeyEvent(ev)
        val t = top ?: return super.dispatchKeyEvent(ev)
        if (ev.action == KeyEvent.ACTION_DOWN) {
            if (Music.on && t !is PlayerScreen) {
                rest()
                val held = ev.repeatCount > 0
                when (k) {
                    KeyEvent.KEYCODE_MEDIA_NEXT -> { if (!held) Music.next(); return true }
                    KeyEvent.KEYCODE_MEDIA_PREVIOUS -> { if (!held) Music.prev(); return true }
                    KeyEvent.KEYCODE_MEDIA_STOP -> { Music.stop(); return true }
                    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PAUSE -> if (Music.playing || t is NowPlayingScreen) { if (!held) Music.toggle(); return true }
                    KeyEvent.KEYCODE_MEDIA_PLAY -> if (t is NowPlayingScreen) { if (!held && !Music.playing) Music.toggle(); return true }
                }
            }
            if (k == KeyEvent.KEYCODE_BACK) {
                if (ev.repeatCount == 0) { if (t.menuOpen) t.handle(ev) else if (Door.up) { Door.dismiss(); t.invalidate() } else if (!t.back()) pop() }
                return true
            }
            // OK held on a title marks it seen; a short press still opens it, on release.
            if (CanvasScreen.isOk(k) && !t.menuOpen && t !is PlayerScreen && (okDown != null || ev.repeatCount == 0 && t.held() != null)) {
                if (ev.repeatCount == 0) { okDown = KeyEvent(ev); okHeld = false }
                else if (!okHeld && okDown != null) { okHeld = true; t.held()?.let { seen(t, it) } }
                return true
            }
            if (t.handle(ev)) return true
        } else if (ev.action == KeyEvent.ACTION_UP && CanvasScreen.isOk(k) && okDown != null) {
            val d = okDown!!; okDown = null
            if (!okHeld) t.handle(d)
            return true
        } else if (ev.action == KeyEvent.ACTION_UP && (k == KeyEvent.KEYCODE_BACK || CanvasScreen.isOk(k))) return true
        return super.dispatchKeyEvent(ev)
    }

    private var okDown: KeyEvent? = null; private var okHeld = false

    private fun seen(s: CanvasScreen, i: Item) {
        if (!(i.playable || i.isShow || i.type == "season")) return
        val w = !i.watched
        Plex.setWatched(i.id, w)
        if (i.isShow || i.type == "season") i.viewedLeafCount = if (w) i.leafCount else 0 else { i.viewCount = if (w) 1 else 0; i.viewOffset = 0 }
        s.say(if (w) "Marked as seen: ${i.line1}" else "Marked not seen: ${i.line1}"); s.invalidate()
        App.ui.postDelayed({ freshen() }, 800)
    }

    private var away = 0L

    private val door = object : BroadcastReceiver() { override fun onReceive(c: Context?, i: Intent?) { Door.ring(i?.getStringExtra("pic") ?: "") { top?.invalidate() } } }

    override fun onStop() {
        super.onStop()
        Lock.close(); if (::main.isInitialized) main.locksChanged()
        unregisterReceiver(door); Door.dismiss()
        // Leaving the app ends playback and frees its memory, so other apps stay quick too.
        if (top is PlayerScreen) pop()
        Music.stop(); Theme.stop()
        away = android.os.SystemClock.uptimeMillis()
    }

    override fun onStart() {
        super.onStart()
        // Only the system and adb (which Home Assistant uses) hold DUMP, so no other app can ring this.
        val f = IntentFilter(Door.ACTION)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(door, f, "android.permission.DUMP", null, Context.RECEIVER_EXPORTED) else registerReceiver(door, f, "android.permission.DUMP", null)
        // Back after a break: start from the top of Home, as when the app first opens.
        if (away > 0 && android.os.SystemClock.uptimeMillis() - away > 10 * 60000L && intent?.data == null) {
            away = 0
            if (stack.size > 1 && top !is ProfilesScreen && top !is PinScreen) home()
            if (top === main) main.toTop()
            Who.atOpen(this)
        }
        top?.onShow()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level == TRIM_MEMORY_UI_HIDDEN || level >= TRIM_MEMORY_BACKGROUND || level == TRIM_MEMORY_RUNNING_CRITICAL) Img.clearMemory()
    }

    override fun onDestroy() { super.onDestroy(); Music.stop(); if (Music.act === this) Music.act = null; App.ui.removeCallbacks(idle); while (stack.isNotEmpty()) { val s = stack.removeAt(stack.size - 1); s.onHide(); s.destroy() } }
}
