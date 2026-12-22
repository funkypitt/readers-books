package com.freedomfighter.readersbooks.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.freedomfighter.readersbooks.App
import com.freedomfighter.readersbooks.R
import com.freedomfighter.readersbooks.data.BookSort
import com.freedomfighter.readersbooks.data.Credentials
import com.freedomfighter.readersbooks.data.CredentialsShare
import com.freedomfighter.readersbooks.data.FolderSort
import com.freedomfighter.readersbooks.data.Settings
import com.freedomfighter.readersbooks.books.BookFormat
import com.freedomfighter.readersbooks.books.Entry
import com.freedomfighter.readersbooks.remote.BOOK_EXTENSIONS
import com.freedomfighter.readersbooks.remote.Folders
import com.freedomfighter.readersbooks.remote.Followed
import com.freedomfighter.readersbooks.remote.TRANSCRIPTS_FOLDER
import com.freedomfighter.readersbooks.remote.Periodicals
import com.freedomfighter.readersbooks.remote.RemoteBook
import com.freedomfighter.readersbooks.remote.Unauthorized
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

// ---------------------------------------------------------------------------------------------
// The library: a drive's e-books listed by folder or all at once, fetched one by one when tapped.
// ---------------------------------------------------------------------------------------------

/** The drive could not be reached at all, as against refusing or failing: nothing to do but wait for a connection. */
fun offline(e: Throwable): Boolean = e is UnknownHostException || e is ConnectException || e is NoRouteToHostException || e is SocketTimeoutException

@Composable
private fun errorText(e: Throwable): String = when {
    e is Unauthorized -> stringResource(R.string.wrong_login)
    offline(e) -> stringResource(R.string.offline_list)
    else -> stringResource(R.string.library_error, e.message ?: e.javaClass.simpleName)
}

/** Why a book could not be fetched. */
@Composable
private fun fetchError(e: Throwable): String = when {
    e is Unauthorized -> stringResource(R.string.wrong_login)
    offline(e) -> stringResource(R.string.offline_drive)
    else -> stringResource(R.string.download_failed, e.message ?: stringResource(R.string.reader_unsupported))
}

fun sizeLabel(bytes: Long): String = when {
    bytes <= 0L -> ""
    bytes < 1_000_000L -> "${(bytes / 1000).coerceAtLeast(1)} KB"
    else -> "%.1f MB".format(bytes / 1e6)
}

private fun dateLabel(millis: Long): String = if (millis == 0L) "" else
    Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))

@Composable
private fun folderSortLabel(sort: FolderSort) = stringResource(when (sort) { FolderSort.NAME -> R.string.sort_name; FolderSort.NEWEST -> R.string.sort_newest; FolderSort.COUNT -> R.string.sort_count })

@Composable
private fun bookSortLabel(sort: BookSort) = stringResource(when (sort) {
    BookSort.NEWEST -> R.string.sort_newest; BookSort.OLDEST -> R.string.sort_oldest; BookSort.NAME -> R.string.sort_name
    BookSort.AUTHOR -> R.string.sort_author; BookSort.OPENED -> R.string.sort_opened
})

/** The orders a list of the library's books can take, as menu items; `set` keeps the one tapped. */
@Composable
private fun bookOrders(set: (BookSort) -> Unit): List<MenuItem> = BookSort.entries.map { o -> MenuItem(bookSortLabel(o)) { set(o) } }

/**
 * Folders of the drive that hold books — every folder, or the top folders only, each standing
 * for everything inside it (menu) — in the chosen order; the setup rows when no drive is set yet.
 */
@Composable
fun LibraryScreen(nav: Nav, app: App) {
    val s by app.prefs.settings.collectAsState()
    val index by app.remote.index.collectAsState()
    val progress by app.remote.progress.collectAsState()
    val error by app.remote.error.collectAsState()
    var menu by remember { mutableStateOf(false) }
    var orderMenu by remember { mutableStateOf(false) }
    var folderMenu by remember { mutableStateOf<String?>(null) }
    var followMenu by remember { mutableStateOf<String?>(null) }
    val followed by app.following.folders.collectAsState()
    var prompt by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val export = rememberCredentialsExport()
    // the scan's notification (Android 13+); refused, the scan still runs, only unseen
    var pendingScan by remember { mutableStateOf<Boolean?>(null) }
    val askNotif = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { pendingScan?.let { app.remote.requestScan(s, it) }; pendingScan = null }
    fun scan(fresh: Boolean) {
        if (android.os.Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            pendingScan = fresh; askNotif.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        } else app.remote.requestScan(s, fresh)
    }
    // the home screen when a drive is set up: back from it leaves the app
    BackHandler(enabled = !nav.atHome) { nav.pop() }
    // a drive just set up, or set up differently, is walked at once; otherwise the drive is only
    // synced by hand (« sync now », « continue the scan »), and only new transcripts are looked for
    LaunchedEffect(s.url, s.username, s.password) {
        if (!s.libraryConfigured || progress != null) return@LaunchedEffect
        if (!app.remote.matches(s)) scan(true)
        else app.remote.refreshFolder(s)
    }
    Page {
        Column(Modifier.fillMaxSize()) {
            ScreenTitle(stringResource(R.string.library), onBack = if (nav.atHome) null else ({ nav.pop() }), trailing = if (s.libraryConfigured) "⋯" else null, onTrailing = { menu = true })
            if (!s.libraryConfigured) {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    Small(stringResource(R.string.library_hint), Modifier.padding(horizontal = rowPadH).padding(top = 16.dp, bottom = 4.dp), maxLines = 12)
                    LibraryAccountRows(s) { prompt = it }
                    Rule(Modifier.padding(vertical = 8.dp))
                    CredentialsRows(app, s, export)
                }
            } else {
                val folders = remember(index, s.libraryFolders, s.libraryExcluded, s.libraryTopFolders, s.folderSort) { app.remote.folders(s) }
                val shown = remember(index, s.libraryFolders, s.libraryExcluded) { app.remote.shown(s) }
                val known = remember(index) { app.remote.knownFolders().filter { it.path.isNotEmpty() } }
                val kinds by app.remote.kinds.collectAsState()
                val sorting by app.remote.sorting.collectAsState()
                val shelfBooks by app.library.books.collectAsState()
                val news = remember(index, kinds, s.libraryFolders, s.libraryExcluded) { app.remote.news(s, kinds) }
                // the books not told apart yet are looked at quietly, a few kilobytes each — during a
                // sync too: the folders that hold books are listed first, the rest takes long
                LaunchedEffect(index, progress) {
                    if (index.scannedAt > 0L)
                        app.remote.sortBooks(s, shelfBooks.filter { it.source != null }.associate { it.source!! to it.magazine })
                }
                LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(top = 6.dp, bottom = 16.dp)) {
                    homeRows(nav, app) { followMenu = it }
                    // the tools, set apart from the books: two buttons, what the sync did or does under them,
                    // and what it asks for (a choice of folders, a scan to carry on, an error) in small print
                    // a file opened with this app from another one: being read, or not readable
                    if (nav.importing) item { Small("…", Modifier.padding(horizontal = rowPadH, vertical = rowPadV)) }
                    else if (nav.importFailed) item { Small(stringResource(R.string.reader_unsupported), Modifier.padding(horizontal = rowPadH, vertical = rowPadV)) }
                    item(key = "tools") {
                        val state = progress?.let { p -> stringResource(R.string.scanning, p.folders, p.books) } ?: if (index.scannedAt > 0L) stringResource(R.string.scanned_at, dateLabel(index.scannedAt)) else null
                        Column(Modifier.padding(top = 10.dp, bottom = 4.dp)) {
                            ToolButtons(listOfNotNull(
                                if (shown.isNotEmpty()) stringResource(R.string.search) to { nav.push(Screen.Search) } else null,
                                stringResource(if (progress == null) R.string.sync_now else R.string.stop_scan) to { if (progress == null) scan(false) else app.remote.cancel() }))
                            state?.let { Small(it, Modifier.fillMaxWidth().padding(horizontal = rowPadH).padding(top = 6.dp), maxLines = 1, align = TextAlign.Center) }
                        }
                    }
                    error?.let { e -> item { Small(errorText(e), Modifier.padding(horizontal = rowPadH, vertical = 6.dp), maxLines = 4) } }
                    // once the drive was walked: keep only some of its folders?
                    if (progress == null && index.complete && index.scannedAt > 0L && !s.libraryFoldersAsked && s.libraryFolders.isEmpty() && known.size > 1) item {
                        ToolNote(stringResource(R.string.folders_offer), stringResource(R.string.folders_offer_hint, known.size)) { app.prefs.setLibraryFoldersAsked(); nav.push(Screen.LibraryFolders) }
                    }
                    if (progress == null && !index.complete && index.scannedAt > 0L) item {
                        ToolNote(stringResource(R.string.continue_scan), stringResource(R.string.scan_interrupted, index.folders, index.books.size)) { scan(false) }
                    }
                    if (progress == null && index.complete && index.failed.isNotEmpty()) item {
                        ToolNote(stringResource(R.string.continue_scan), stringResource(R.string.folders_unread, index.failed.size)) { scan(false) }
                    }
                    if (folders.isEmpty() && progress == null && error == null && index.complete && index.scannedAt > 0L) item { Small(stringResource(R.string.no_books_found), Modifier.padding(horizontal = rowPadH, vertical = rowPadV), maxLines = 4) }
                    // then the books of the drive, and nothing else: its collections and its folders
                    if (shown.isNotEmpty()) item(key = "drive") { SectionLabel(stringResource(R.string.on_the_drive)) }
                    // the newspapers and magazines, together, the newest first: there only when the library has some
                    if (news.isNotEmpty()) item {
                        val line = listOfNotNull(pluralStringResource(R.plurals.n_issues, news.size, news.size),
                            stringResource(R.string.latest_issue, dateLabel(app.remote.issueDate(news[0], kinds))),
                            sorting?.let { stringResource(R.string.looking_for_more, it.first, it.second) }).joinToString(" · ")
                        TextRow(stringResource(R.string.news), secondary = line) { nav.push(Screen.News) }
                    }
                    if (shown.isNotEmpty()) item { TextRow(stringResource(R.string.all_books), secondary = pluralStringResource(R.plurals.n_books, shown.size, shown.size)) { nav.push(Screen.AllBooks) } }
                    items(folders, key = { it.path }) { f ->
                        // a top folder says how many folders it spans; its books are listed with them
                        val line = listOfNotNull(pluralStringResource(R.plurals.n_books, f.count, f.count),
                            if (f.subfolders > 1) pluralStringResource(R.plurals.n_folders, f.subfolders, f.subfolders) else null,
                            if (s.folderSort == FolderSort.NEWEST && f.modified > 0L) dateLabel(f.modified) else null).joinToString(" · ")
                        TextRow(f.path.ifEmpty { stringResource(R.string.root_folder) }, secondary = line,
                            onLongPress = if (f.path.isNotEmpty()) ({ folderMenu = f.path }) else null) { nav.push(Screen.Folder(f.path, group = s.libraryTopFolders && f.path.isNotEmpty())) }
                    }
                }
            }
            Box(Modifier.windowInsetsPadding(WindowInsets.navigationBars))
        }
        // a folder held long: left out of the library, with everything inside it
        folderMenu?.let { path ->
            TextMenu(path, listOf(
                // followed: its new books are one tap away, at the top of the library
                if (followed.any { it.folder == path }) MenuItem(stringResource(R.string.unfollow_folder)) { app.following.unfollow(path) }
                else MenuItem(stringResource(R.string.follow_folder), secondary = stringResource(R.string.follow_folder_hint)) { app.following.follow(path) },
                MenuItem(stringResource(R.string.leave_out), secondary = stringResource(R.string.leave_out_hint)) { app.prefs.setLibraryExcluded(s.libraryExcluded + path); folderMenu = null }
            ), onDismiss = { folderMenu = null })
        }
        followMenu?.let { path ->
            TextMenu(path, listOf(
                MenuItem(stringResource(R.string.issues_on_phone)) { nav.push(Screen.Issues(folder = path)) },
                MenuItem(stringResource(R.string.whole_folder)) { nav.push(Screen.Folder(path, group = s.libraryTopFolders && Folders.top(path) == path)) },
                MenuItem(stringResource(R.string.unfollow_folder)) { app.following.unfollow(path) }
            ), onDismiss = { followMenu = null })
        }
        if (menu) TextMenu(null, listOfNotNull(
            if (progress == null && (!index.complete || index.failed.isNotEmpty())) MenuItem(stringResource(R.string.continue_scan)) { scan(false) } else null,
            if (progress == null) MenuItem(stringResource(R.string.scan_again)) { scan(true) } else MenuItem(stringResource(R.string.stop_scan)) { app.remote.cancel() },
            MenuItem(stringResource(if (s.libraryTopFolders) R.string.every_folder else R.string.group_top), secondary = stringResource(if (s.libraryTopFolders) R.string.every_folder_hint else R.string.group_top_hint)) { app.prefs.setLibraryTopFolders(!s.libraryTopFolders) },
            MenuItem(stringResource(R.string.order), secondary = folderSortLabel(s.folderSort)) { orderMenu = true },
            if (index.books.isNotEmpty()) MenuItem(stringResource(R.string.search)) { nav.push(Screen.Search) } else null,
            MenuItem(stringResource(R.string.library_folders)) { nav.push(Screen.LibraryFolders) },
            MenuItem(stringResource(R.string.settings)) { nav.push(Screen.Settings) }
        ), onDismiss = { menu = false })
        if (orderMenu) TextMenu(stringResource(R.string.order), FolderSort.entries.map { o -> MenuItem(folderSortLabel(o)) { app.prefs.setFolderSort(o) } }, onDismiss = { orderMenu = false })
        LibraryAccountPrompt(app, s, prompt) { prompt = null }
        CredentialsExportMenu(export)
    }
}

/**
 * Tools of a page, not books: a row of buttons drawn as such (a thin frame, the text a size
 * smaller than a book's), so they never pass for a folder or a collection.
 */
@Composable
internal fun ToolButtons(items: List<Pair<String, () -> Unit>>) {
    val colors = LocalColors.current
    Row(Modifier.fillMaxWidth().padding(horizontal = if (colors.tiles) tileGap else rowPadH - 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        items.forEach { (label, action) ->
            val interaction = remember { MutableInteractionSource() }
            val pressed by interaction.collectIsPressedAsState()
            val shape = RoundedCornerShape(if (colors.tiles) tileCorner else 10.dp)
            Box(
                Modifier.weight(1f).clip(shape)
                    .background(if (colors.tiles) (if (pressed) colors.press else colors.tile) else Color.Transparent)
                    .then(if (colors.tiles) Modifier else Modifier.border(1.dp, colors.rule, shape))
                    .clickable(interactionSource = interaction, indication = null, onClick = action)
                    .padding(vertical = 14.dp),
                contentAlignment = Alignment.Center
            ) { T(label, size = LocalTypo.current.small * 1.15f, maxLines = 1, align = TextAlign.Center) }
        }
    }
}

/** Something the library asks for, under its tools: small, one tap. */
@Composable
internal fun ToolNote(text: String, hint: String, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().noRippleClickable(onClick = onClick).padding(horizontal = rowPadH, vertical = 8.dp)) {
        T("› $text", size = LocalTypo.current.small * 1.1f, maxLines = 2, align = TextAlign.Start)
        Small(hint, maxLines = 2, align = TextAlign.Start)
    }
}

/** The name over a part of a list, in small capitals, with a rule: where the books begin. */
@Composable
internal fun SectionLabel(text: String) {
    Column(Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 2.dp)) {
        Rule(Modifier.padding(horizontal = rowPadH))
        Small(text.uppercase(), Modifier.padding(horizontal = rowPadH).padding(top = 10.dp), maxLines = 1, align = TextAlign.Start)
    }
}

/**
 * The top of the library: the book read last, one tap from its page, and the books on this
 * phone (the shelf). Rows of a LazyColumn.
 */
private fun androidx.compose.foundation.lazy.LazyListScope.homeRows(nav: Nav, app: App, onFollowMenu: (String) -> Unit) {
    item(key = "home-continue") {
        val books by app.library.books.collectAsState()
        val last = remember(books) { books.filter { it.opened > 0L }.maxByOrNull { it.opened } }
        last?.let { e -> TextRow(e.title, secondary = stringResource(R.string.continue_reading) + " · ${e.progress}%") { nav.push(Screen.Book(e.id)) } }
    }
    // the followed folders, each with its new books counted from the last listing (no network here)
    item(key = "home-followed") {
        val followed by app.following.folders.collectAsState()
        Column { followed.forEach { f -> FollowedRow(nav, app, f) { onFollowMenu(f.folder) } } }
    }
    item(key = "home-shelf") {
        val books by app.library.books.collectAsState()
        TextRow(stringResource(R.string.on_this_phone), secondary = pluralStringResource(R.plurals.n_books, books.size, books.size)) { nav.push(Screen.Shelf) }
    }
}

/**
 * A followed folder: its name and how many new books it has. Nothing comes by itself: one tap
 * lists that folder again and fetches its new books, one after the other (their count on the
 * second line), then opens the new one — or, when several came or none, the folder's issues on
 * the phone. Held long: the issues, the whole folder, stop following.
 */
@Composable
private fun FollowedRow(nav: Nav, app: App, f: Followed, onLongPress: () -> Unit) {
    val s by app.prefs.settings.collectAsState()
    val index by app.remote.index.collectAsState()
    val shelf by app.library.books.collectAsState()
    val fetching by app.following.fetching.collectAsState()
    val failed by app.following.failed.collectAsState()
    val scope = rememberCoroutineScope()
    val fresh = remember(index, shelf, f) { app.following.fresh(f, index.books, shelf) }
    val now = fetching[f.folder]
    val error = failed[f.folder]
    val line = when {
        now != null && now.total == 0 -> stringResource(R.string.follow_looking)
        now != null -> stringResource(R.string.follow_fetching, (now.done + 1).coerceAtMost(now.total), now.total)
        error != null -> fetchError(error)
        fresh.isEmpty() && f.checkedAt > 0L -> stringResource(R.string.follow_nothing_new, whenLabel(f.checkedAt, stringResource(R.string.yesterday)))
        else -> stringResource(R.string.follow_tap)
    }
    val name = f.folder.substringAfterLast('/')
    TextRow(if (fresh.isEmpty()) name else name + " · " + pluralStringResource(R.plurals.n_new, fresh.size, fresh.size), secondary = line, onLongPress = onLongPress) {
        if (now != null) return@TextRow
        scope.launch {
            app.following.fetch(s, f.folder).await().onSuccess { got -> if (got.size == 1) nav.openBook(got[0]) else nav.push(Screen.Issues(folder = f.folder)) }
        }
    }
}

/**
 * The books of one folder, in the chosen order: the folder alone, or with the folders inside it
 * (the menu; a top folder standing for a `group` always has them), each book then naming its
 * folder. Tap fetches the book and opens it.
 */
@Composable
fun FolderScreen(nav: Nav, app: App, path: String, group: Boolean = false) {
    val s by app.prefs.settings.collectAsState()
    val index by app.remote.index.collectAsState()
    val shelf by app.library.books.collectAsState()
    val opened = remember(shelf) { openedOnShelf(shelf) }
    val subfolders = group || s.librarySubfolders
    val hasSubfolders = remember(index, s.libraryFolders, s.libraryExcluded) { app.remote.hasSubfolders(s, path) }
    val books = remember(index, opened, s.librarySort, s.libraryFolders, s.libraryExcluded, subfolders) {
        Folders.sortBooks(app.remote.books(s, path, subfolders), s.librarySort, opened)
    }
    val withSubfolders = stringResource(R.string.with_subfolders)
    BookList(nav, app, if (group) path else path.substringAfterLast('/').ifEmpty { stringResource(R.string.root_folder) }, books,
        order = listOfNotNull(bookSortLabel(s.librarySort), if (subfolders && hasSubfolders) withSubfolders else null).joinToString(" · "),
        orders = bookOrders { app.prefs.setLibrarySort(it) },
        footer = if (!group && hasSubfolders) listOf(MenuItem(stringResource(if (subfolders) R.string.this_folder_only else R.string.with_subfolders)) { app.prefs.setLibrarySubfolders(!subfolders) }) else emptyList(),
        showFolder = subfolders, base = path, opened = if (s.librarySort == BookSort.OPENED) opened else null)
}

/** When each book of the library was last opened here, by its reference on the drive. */
private fun openedOnShelf(shelf: List<Entry>): Map<String, Long> = shelf.filter { it.source != null }.associate { it.source!! to maxOf(it.opened, it.added) }

/**
 * Every book of the drive in one list, the folders left out: by last change (newest first), by
 * name, by author, or by when this app last opened them. The folder's name stays on the second line.
 */
@Composable
fun NewsScreen(nav: Nav, app: App) {
    val s by app.prefs.settings.collectAsState()
    val index by app.remote.index.collectAsState()
    val kinds by app.remote.kinds.collectAsState()
    val books = remember(index, kinds, s.libraryFolders, s.libraryExcluded) { app.remote.news(s, kinds) }
    val toggle = listOf(MenuItem(stringResource(if (s.newsByPeriodical) R.string.every_issue else R.string.by_periodical),
        secondary = stringResource(if (s.newsByPeriodical) R.string.every_issue_hint else R.string.by_periodical_hint)) { app.prefs.setNewsByPeriodical(!s.newsByPeriodical) },
        kioskToggle(app, s),
        MenuItem(stringResource(if (s.newsRefresh) R.string.no_refresh_on_opening else R.string.refresh_on_opening),
            secondary = stringResource(if (s.newsRefresh) R.string.no_refresh_on_opening_hint else R.string.refresh_on_opening_hint)) { app.prefs.setNewsRefresh(!s.newsRefresh) })
    val periodicals = remember(books, kinds) { app.remote.periodicals(s, kinds) }
    // opening the news looks for new issues, in the folders that hold issues (unless it was turned off)
    val refreshing by app.remote.newsRefreshing.collectAsState()
    LaunchedEffect(s.newsRefresh) {
        if (s.newsRefresh) app.remote.refreshNews(s, app.library.books.value.filter { it.source != null }.associate { it.source!! to it.magazine })
    }
    val looking = if (refreshing) " · " + stringResource(R.string.looking_for_issues) else ""
    if (!s.newsByPeriodical) {
        // the newsstand names each issue by its periodical
        val names = remember(periodicals) { periodicals.flatMap { p -> p.issues.map { it.ref to p.name } }.toMap() }
        BookList(nav, app, stringResource(R.string.news), books, showFolder = true,
            order = pluralStringResource(R.plurals.n_issues, books.size, books.size) + " · " + stringResource(R.string.newest_first) + looking,
            orders = toggle, dated = { app.remote.issueDate(it, kinds) },
            masthead = if (s.newsKiosk) ({ names[it.ref] ?: it.title }) else null)
        return
    }
    // by periodical: the one with the latest issue first, its issues one tap further
    var menu by remember { mutableStateOf(false) }
    val pending by app.downloads.pending.collectAsState()
    val scope = rememberCoroutineScope()
    var failed by remember { mutableStateOf<Throwable?>(null) }
    BackHandler { nav.pop() }
    Page {
        Column(Modifier.fillMaxSize()) {
            ScreenTitle(stringResource(R.string.news), onBack = { nav.pop() }, trailing = "⋯", onTrailing = { menu = true })
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(top = 6.dp, bottom = 16.dp)) {
                item { Small(pluralStringResource(R.plurals.n_periodicals, periodicals.size, periodicals.size) + " · " + stringResource(R.string.latest_issue_first) + looking,
                    Modifier.padding(horizontal = rowPadH).padding(top = 8.dp, bottom = 4.dp), maxLines = 1) }
                failed?.let { e -> item { Small(fetchError(e), Modifier.padding(horizontal = rowPadH, vertical = rowPadV), maxLines = 4) } }
                items(periodicals, key = { it.key }) { p ->
                    // the newsstand: each periodical by the front page of its latest issue; a headline opens that issue at its article
                    val latest = p.issues.first()
                    if (s.newsKiosk) IssueCard(app, s, latest, p.name,
                        listOf(pluralStringResource(R.plurals.n_issues, p.issues.size, p.issues.size), stringResource(R.string.latest_issue, dateLabel(p.latest)),
                            if (latest.ref in pending) stringResource(R.string.downloading) else "").filter { it.isNotEmpty() }.joinToString(" · "),
                        onClick = { nav.push(Screen.Periodical(p.key)) }, onLongPress = {},
                        onArticle = { headline, path ->
                            if (app.library.bySource(latest.ref) != null || latest.ref !in pending) {
                                failed = null
                                scope.launch { openIssue(nav, app, s, latest, headline, path).onFailure { failed = it } }
                            }
                        })
                    else TextRow(p.name, secondary = pluralStringResource(R.plurals.n_issues, p.issues.size, p.issues.size) + " · " + stringResource(R.string.latest_issue, dateLabel(p.latest)),
                        size = LocalTypo.current.title) { nav.push(Screen.Periodical(p.key)) }
                }
            }
            Box(Modifier.windowInsetsPadding(WindowInsets.navigationBars))
        }
        if (menu) TextMenu(stringResource(R.string.news), toggle, onDismiss = { menu = false },
            footer = listOf(MenuItem(stringResource(R.string.search)) { nav.push(Screen.Search) }))
    }
}

/** The issues of one periodical of the news, the newest first, each named by its own title. */
@Composable
fun PeriodicalScreen(nav: Nav, app: App, key: String) {
    val s by app.prefs.settings.collectAsState()
    val index by app.remote.index.collectAsState()
    val kinds by app.remote.kinds.collectAsState()
    val periodical = remember(index, kinds, s.libraryFolders, s.libraryExcluded, key) { app.remote.periodicals(s, kinds).firstOrNull { it.key == key } }
    val books = periodical?.issues ?: emptyList()
    BookList(nav, app, periodical?.name ?: stringResource(R.string.news), books,
        order = pluralStringResource(R.plurals.n_issues, books.size, books.size) + " · " + stringResource(R.string.newest_first),
        orders = listOf(kioskToggle(app, s)), dated = { app.remote.issueDate(it, kinds) }, titled = { Periodicals.issueTitle(it, app.remote.issueTitle(it, kinds)) },
        masthead = if (s.newsKiosk) ({ periodical?.name ?: it.title }) else null)
}

/**
 * An issue of the drive opened: fetched first when it is not on the phone. With a `headline` of
 * its front page (and the `path` of that article's page when it is known) it opens at that
 * article — where it was left, else at its top; an issue that has no such article opens as it
 * always does.
 */
private suspend fun openIssue(nav: Nav, app: App, s: Settings, b: RemoteBook, headline: String? = null, path: String? = null): Result<Entry> {
    val got = app.library.bySource(b.ref)?.let { Result.success(it) } ?: app.downloads.fetch(s, b)
    val e = got.getOrNull() ?: return got
    val start = if (headline == null) null else withContext(Dispatchers.IO) { runCatching { app.library.book(e).chapterOf(path, headline) }.getOrNull() }
    if (start == null) { nav.openBook(e); return got }
    val at = e.places[start]
    app.library.savePosition(e.id, at?.chapter ?: start, at?.charOffset ?: 0, e.progress, article = if (e.magazine) start else null)
    nav.push(Screen.Book(e.id))
    return got
}

/** The news as a newsstand, or back as plain lines: offered in the menus of the news. */
@Composable
private fun kioskToggle(app: App, s: Settings) = MenuItem(stringResource(if (s.newsKiosk) R.string.plain_list else R.string.newsstand),
    secondary = stringResource(if (s.newsKiosk) R.string.plain_list_hint else R.string.newsstand_hint)) { app.prefs.setNewsKiosk(!s.newsKiosk) }

@Composable
fun AllBooksScreen(nav: Nav, app: App) {
    val s by app.prefs.settings.collectAsState()
    val index by app.remote.index.collectAsState()
    val shelf by app.library.books.collectAsState()
    val opened = remember(shelf) { openedOnShelf(shelf) }
    val books = remember(index, opened, s.allBooksSort, s.libraryFolders, s.libraryExcluded) { Folders.sortBooks(app.remote.shown(s), s.allBooksSort, opened) }
    BookList(nav, app, stringResource(R.string.all_books), books, showFolder = true,
        order = bookSortLabel(s.allBooksSort), orders = bookOrders { app.prefs.setAllBooksSort(it) },
        opened = if (s.allBooksSort == BookSort.OPENED) opened else null)
}

/**
 * The books of the library found by what is typed: every word must be in the name, the author
 * or the folder, accents and case aside; in the order of « all books ». The keyboard opens with
 * the page, and the list follows each letter.
 */
@Composable
fun SearchScreen(nav: Nav, app: App) {
    val s by app.prefs.settings.collectAsState()
    val index by app.remote.index.collectAsState()
    val shelf by app.library.books.collectAsState()
    val opened = remember(shelf) { openedOnShelf(shelf) }
    var query by rememberSaveable { mutableStateOf("") }
    val books = remember(index, opened, s.allBooksSort, s.libraryFolders, s.libraryExcluded, query) {
        Folders.sortBooks(Folders.search(app.remote.shown(s), query), s.allBooksSort, opened)
    }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    BookList(nav, app, stringResource(R.string.search), books, showFolder = true,
        order = if (query.isBlank()) "" else pluralStringResource(R.plurals.n_books, books.size, books.size) + " · " + bookSortLabel(s.allBooksSort),
        orders = bookOrders { app.prefs.setAllBooksSort(it) },
        opened = if (s.allBooksSort == BookSort.OPENED) opened else null,
        empty = if (query.isBlank()) null else stringResource(R.string.no_book_matches),
        searchable = false,
        header = {
            ReaderTextField(query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = rowPadH, vertical = 10.dp).focusRequester(focus),
                placeholder = stringResource(R.string.search_hint), imeAction = ImeAction.Search)
            Rule()
        })
}

/**
 * A list of the drive's books under a title, with the current order named above it and the
 * orders offered in the ⋯ menu (`footer` = what else the menu offers). Tap fetches the book
 * (once) and opens it; held long, a book is fetched to be kept on the phone, or its copy on the
 * shelf is kept, renewed from the drive or removed. `showFolder` names each book's folder on its
 * line, as seen from `base`; `opened` adds when this app last opened each book. `header` sits
 * between the title and the list, `empty` is said when the list has nothing, and the menu
 * offers the search unless this is the search itself. With `masthead` (the periodical's name
 * of an issue) the list is a newsstand: each issue is a card with its front page ([IssueCard]).
 */
@Composable
private fun BookList(nav: Nav, app: App, title: String, books: List<RemoteBook>, order: String, orders: List<MenuItem>, footer: List<MenuItem> = emptyList(), showFolder: Boolean = false, base: String = "", opened: Map<String, Long>? = null,
                     empty: String? = null, searchable: Boolean = true, header: (@Composable () -> Unit)? = null, dated: (RemoteBook) -> Long = { it.modified }, titled: (RemoteBook) -> String = { it.title },
                     masthead: ((RemoteBook) -> String)? = null) {
    val s by app.prefs.settings.collectAsState()
    val shelf by app.library.books.collectAsState()
    val pending by app.downloads.pending.collectAsState()
    val background by app.downloads.failed.collectAsState()
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf(false) }
    var bookMenu by remember { mutableStateOf<RemoteBook?>(null) }
    var failed by remember { mutableStateOf<Throwable?>(null) }
    val rootFolder = stringResource(R.string.root_folder)
    val yesterday = stringResource(R.string.yesterday)
    fun open(b: RemoteBook, headline: String? = null, path: String? = null) {
        if (app.library.bySource(b.ref) == null && b.ref in pending) return
        failed = null
        scope.launch { openIssue(nav, app, s, b, headline, path).onFailure { failed = it } }
    }
    BackHandler { nav.pop() }
    Page {
        Column(Modifier.fillMaxSize()) {
            ScreenTitle(title, onBack = { nav.pop() }, trailing = "⋯", onTrailing = { menu = true })
            header?.invoke()
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(top = 6.dp, bottom = 16.dp)) {
                if (order.isNotEmpty()) item { Small(order, Modifier.padding(horizontal = rowPadH).padding(top = 8.dp, bottom = 4.dp), maxLines = 1) }
                if (books.isEmpty() && empty != null) item { Small(empty, Modifier.padding(horizontal = rowPadH, vertical = rowPadV), maxLines = 2) }
                failed?.let { e -> item { Small(fetchError(e), Modifier.padding(horizontal = rowPadH, vertical = rowPadV), maxLines = 4) } }
                background?.let { (b, e) -> item { Small(b.title + " — " + fetchError(e), Modifier.noRippleClickable { app.downloads.seen() }.padding(horizontal = rowPadH, vertical = rowPadV), maxLines = 4) } }
                items(books, key = { it.ref }) { b ->
                    val copy = shelf.firstOrNull { it.source == b.ref }
                    val openedLabel = opened?.get(b.ref)?.let { stringResource(R.string.opened_on, whenLabel(it, yesterday)) } ?: ""
                    val line = listOf(
                        if (b.ref in pending) stringResource(R.string.downloading) else if (copy?.kept == true) stringResource(R.string.kept) else if (copy != null) stringResource(R.string.on_shelf) else "",
                        if (copy != null && app.downloads.newer(copy, b)) stringResource(R.string.newer_on_drive) else "",
                        openedLabel, if (showFolder) Folders.relative(base, b.folder).ifEmpty { if (base.isEmpty()) rootFolder else "" } else "",
                        dateLabel(dated(b)), b.extension, sizeLabel(b.size)
                    ).filter { it.isNotEmpty() }.joinToString(" · ")
                    if (masthead != null) {
                        val state = if (b.ref in pending) stringResource(R.string.downloading) else if (copy?.kept == true) stringResource(R.string.kept) else if (copy != null) stringResource(R.string.on_shelf) else ""
                        IssueCard(app, s, b, masthead(b), listOf(dateLabel(dated(b)), state).filter { it.isNotEmpty() }.joinToString(" · "), onClick = { open(b) }, onLongPress = { bookMenu = b },
                            onArticle = { headline, path -> open(b, headline, path) })
                        return@items
                    }
                    val interaction = remember { MutableInteractionSource() }
                    Column(Modifier.fillMaxWidth().tileCard(rowSurface(interaction)).pressable(onClick = { open(b) }, onLongPress = { bookMenu = b }, interactionSource = interaction).padding(horizontal = rowInset(), vertical = rowPadV * 0.7f)) {
                        T(titled(b), size = LocalTypo.current.title, maxLines = 2)
                        Small(line, maxLines = 1)
                    }
                }
            }
            Box(Modifier.windowInsetsPadding(WindowInsets.navigationBars))
        }
        val search = stringResource(R.string.search)
        if (menu) TextMenu(stringResource(R.string.order), orders, onDismiss = { menu = false },
            footer = footer + listOfNotNull(if (searchable) MenuItem(search) { nav.push(Screen.Search) } else null))
        // a book held long: on the phone to stay, or its copy there dealt with
        bookMenu?.let { b ->
            val copy = shelf.firstOrNull { it.source == b.ref }
            TextMenu(b.title, buildList {
                add(MenuItem(stringResource(R.string.read)) { open(b) })
                if (copy == null) add(MenuItem(stringResource(R.string.keep_on_phone), secondary = stringResource(R.string.keep_on_phone_hint)) { app.downloads.keep(s, b) })
                else {
                    add(MenuItem(stringResource(if (copy.kept) R.string.unkeep else R.string.keep_on_phone)) { app.library.setKept(copy.id, !copy.kept) })
                    if (app.downloads.newer(copy, b)) add(MenuItem(stringResource(R.string.download_again), secondary = stringResource(R.string.download_again_hint)) { app.downloads.keep(s, b, again = true) })
                    add(MenuItem(stringResource(R.string.remove), secondary = stringResource(R.string.remove_copy_hint)) { app.library.remove(copy.id) })
                }
            }, onDismiss = { bookMenu = null })
        }
    }
}

/**
 * The folders of the drive that make the library: every folder seen to hold books, the chosen
 * ones inverted along with what is inside them; a tap chooses or un-chooses. Held long, a folder
 * is left out (or taken back in): out with everything inside it, whatever is chosen, and skipped
 * by the syncs. Left changed, the library syncs quietly, so folders taken back in are read again.
 */
@Composable
fun LibraryFoldersScreen(nav: Nav, app: App) {
    val s by app.prefs.settings.collectAsState()
    val index by app.remote.index.collectAsState()
    val known = remember(index) { app.remote.knownFolders().filter { it.path.isNotEmpty() } }
    val chosen = s.libraryFolders
    val excluded = s.libraryExcluded
    val before = remember { s.libraryFolders to s.libraryExcluded }
    var folderMenu by remember { mutableStateOf<String?>(null) }
    var followMenu by remember { mutableStateOf<String?>(null) }
    val followed by app.following.folders.collectAsState()
    val rootFolder = stringResource(R.string.root_folder)
    val leftOut = stringResource(R.string.left_out)
    fun leave() { if (s.libraryFolders to s.libraryExcluded != before) app.remote.syncQuietly(s); nav.pop() }
    BackHandler { leave() }
    Page {
        Column(Modifier.fillMaxSize()) {
            ScreenTitle(stringResource(R.string.library_folders), onBack = { leave() })
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(top = 6.dp, bottom = 16.dp)) {
                item { Small(stringResource(R.string.library_folders_hint), Modifier.padding(horizontal = rowPadH).padding(top = 8.dp, bottom = 4.dp), maxLines = 10) }
                item { TextRow(stringResource(R.string.whole_drive), inverted = chosen.isEmpty()) { if (chosen.isNotEmpty()) app.prefs.setLibraryFolders(emptyList()) } }
                items(known, key = { it.path }) { f ->
                    val isChosen = f.path in chosen
                    val out = Folders.leftOut(excluded, f.path)
                    val outBy = excluded.firstOrNull { it != f.path && Folders.under(it, f.path) }
                    val part = Folders.partOf(chosen, f.path)
                    val count = pluralStringResource(R.plurals.n_books, f.count, f.count)
                    val secondary = when {
                        outBy != null -> count + " · " + leftOut + " · " + stringResource(R.string.in_folder, outBy)
                        out -> count + " · " + leftOut
                        part != null -> count + " · " + stringResource(R.string.in_folder, part.ifEmpty { rootFolder })
                        else -> count
                    }
                    TextRow(f.path, inverted = chosen.isNotEmpty() && Folders.inLibrary(chosen, f.path, excluded), secondary = secondary,
                        onLongPress = { folderMenu = f.path }) {
                        if (out) folderMenu = f.path
                        else if (isChosen) app.prefs.setLibraryFolders(chosen - f.path)
                        else if (part == null) app.prefs.setLibraryFolders(chosen + f.path)
                    }
                }
            }
            Box(Modifier.windowInsetsPadding(WindowInsets.navigationBars))
        }
        folderMenu?.let { path ->
            val item = if (path in excluded) MenuItem(stringResource(R.string.take_back)) { app.prefs.setLibraryExcluded(excluded - path); folderMenu = null }
                else MenuItem(stringResource(R.string.leave_out), secondary = stringResource(R.string.leave_out_hint)) { app.prefs.setLibraryExcluded(excluded + path); folderMenu = null }
            TextMenu(path, listOf(item), onDismiss = { folderMenu = null })
        }
    }
}

// ---------------------------------------------------------------------------------------------
// A book of the shelf sent to the drive, to be a book of the library from then on.
// ---------------------------------------------------------------------------------------------

/** A book of the shelf may be sent when there is a library, it is not from it, and a sync of the drive would list its kind (not plain text). */
fun canSend(s: Settings, e: Entry): Boolean =
    s.libraryConfigured && e.format != BookFormat.TXT && e.source?.let { it.startsWith("http://") || it.startsWith("https://") } != true

/** The file name a book goes to the drive under: the one it was opened with when it was a book's, else its title, with the format's extension. */
fun sendName(e: Entry): String {
    val kept = e.sourceName?.takeIf { it.substringAfterLast('.', "").lowercase() in BOOK_EXTENSIONS }
    val ext = kept?.substringAfterLast('.') ?: e.format.name.lowercase()
    val stem = (kept?.substringBeforeLast('.') ?: e.title).replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), " ").trim().replace(Regex("\\s+"), " ").take(120).ifEmpty { "book" }
    return "$stem.$ext"
}

/**
 * Where in the library a book of the shelf goes: the folders of the drive that hold books (those
 * of the library, when only some folders make it), the one used last time first. A tap sends the
 * book there; it then stands on the shelf as a book of the library, and the drive's listing says so at once.
 */
@Composable
fun SendToLibraryScreen(nav: Nav, app: App, id: String) {
    val s by app.prefs.settings.collectAsState()
    val index by app.remote.index.collectAsState()
    val books by app.library.books.collectAsState()
    val entry = books.firstOrNull { it.id == id }
    val scope = rememberCoroutineScope()
    var sending by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf<Throwable?>(null) }
    var done by remember { mutableStateOf<String?>(null) }      // the folder the book went to
    val rootFolder = stringResource(R.string.root_folder)
    val lastTime = stringResource(R.string.last_time)
    val counts = remember(index) { app.remote.knownFolders().associate { it.path to it.count } }
    val folders = remember(index, s.libraryFolders, s.libraryExcluded, s.sendFolder) {
        (counts.keys + s.libraryFolders + "")
            .filter { Folders.inLibrary(s.libraryFolders, it, s.libraryExcluded) && !Folders.under(TRANSCRIPTS_FOLDER, it) }
            .distinct().sortedWith(compareBy({ it != s.sendFolder }, { it.lowercase() }))
    }
    BackHandler { nav.pop() }
    if (entry == null) { nav.pop(); return }
    fun send(folder: String) {
        if (sending || done != null) return
        sending = true; failed = null
        scope.launch {
            val r = runCatching { withContext(Dispatchers.IO) { app.remote.send(s, folder, sendName(entry), app.library.file(entry)) } }
            sending = false
            r.onSuccess { b ->
                app.library.link(entry.id, b.ref, b.name)
                app.prefs.setSendFolder(folder)
                // the page it is at goes next to it right away, for the other devices
                app.highlights.place(entry.id)
                done = folder
            }
            r.onFailure { failed = it }
        }
    }
    Page {
        Column(Modifier.fillMaxSize()) {
            ScreenTitle(stringResource(R.string.send_to_library), onBack = { nav.pop() })
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(top = 6.dp, bottom = 16.dp)) {
                item { T(entry.title, Modifier.padding(horizontal = rowPadH).padding(top = 8.dp), size = LocalTypo.current.title, maxLines = 2) }
                done?.let { f -> item { Small(stringResource(R.string.sent_to_library, entry.title, f.ifEmpty { rootFolder }), Modifier.padding(horizontal = rowPadH, vertical = rowPadV), maxLines = 6) } }
                if (done == null) item { Small(stringResource(R.string.send_to_library_hint), Modifier.padding(horizontal = rowPadH).padding(top = 8.dp, bottom = 4.dp), maxLines = 12) }
                if (sending) item { Small(stringResource(R.string.sending_book), Modifier.padding(horizontal = rowPadH, vertical = rowPadV), maxLines = 1) }
                failed?.let { e -> item { Small(if (e is Unauthorized) stringResource(R.string.wrong_login) else stringResource(R.string.send_failed, e.message ?: e.javaClass.simpleName), Modifier.padding(horizontal = rowPadH, vertical = rowPadV), maxLines = 4) } }
                if (done == null) items(folders, key = { it }) { f ->
                    val count = counts[f]?.let { pluralStringResource(R.plurals.n_books, it, it) }
                    TextRow(f.ifEmpty { rootFolder }, secondary = listOfNotNull(count, if (f == s.sendFolder) lastTime else null).joinToString(" · ").ifEmpty { null }) { send(f) }
                }
            }
            Box(Modifier.windowInsetsPadding(WindowInsets.navigationBars))
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Account rows, shared by the library's first screen and the settings.
// ---------------------------------------------------------------------------------------------

/** The three fields; `onEdit` names the one tapped ("url", "username", "password"). */
@Composable
fun LibraryAccountRows(s: Settings, onEdit: (String) -> Unit) {
    TextRow(s.url.ifBlank { stringResource(R.string.webdav_url) }, secondary = stringResource(R.string.webdav_url)) { onEdit("url") }
    TextRow(s.username.ifBlank { stringResource(R.string.username) }, secondary = stringResource(R.string.username)) { onEdit("username") }
    TextRow(if (s.password.isEmpty()) stringResource(R.string.password) else "••••••••", secondary = stringResource(R.string.password)) { onEdit("password") }
}

/** Where Reader's Notes keeps its notes, for the note of each book's highlights; the login is the library's unless another is given. */
@Composable
fun NotesAccountRows(s: Settings, onEdit: (String) -> Unit) {
    TextRow(s.notesUrl.ifBlank { stringResource(R.string.notes_folder) }, secondary = stringResource(R.string.notes_folder)) { onEdit("notes_url") }
    TextRow(s.notesUsername.ifBlank { stringResource(R.string.same_as_library) }, secondary = stringResource(R.string.notes_username)) { onEdit("notes_username") }
    TextRow(if (s.notesPassword.isEmpty()) stringResource(R.string.same_as_library) else "••••••••", secondary = stringResource(R.string.notes_password)) { onEdit("notes_password") }
}

/** The prompt for one field, as an overlay; the stored index is dropped when the drive changes. */
@Composable
fun LibraryAccountPrompt(app: App, s: Settings, field: String?, onClose: () -> Unit) {
    field ?: return
    val title = stringResource(when (field) {
        "url" -> R.string.webdav_url; "username" -> R.string.username
        "notes_url" -> R.string.notes_folder; "notes_username" -> R.string.notes_username; "notes_password" -> R.string.notes_password
        else -> R.string.password
    })
    val initial = when (field) { "url" -> s.url; "username" -> s.username; "notes_url" -> s.notesUrl; "notes_username" -> s.notesUsername; else -> "" }
    TextPrompt(title, initial, password = field.endsWith("password"), onDone = { v ->
        when (field) {
            "notes_url" -> app.prefs.setNotes(v, s.notesUsername, s.notesPassword)
            "notes_username" -> app.prefs.setNotes(s.notesUrl, v, s.notesPassword)
            "notes_password" -> app.prefs.setNotes(s.notesUrl, s.notesUsername, v)
            "url" -> app.prefs.setLibrary(v, s.username, s.password)
            "username" -> app.prefs.setLibrary(s.url, v, s.password)
            else -> app.prefs.setLibrary(s.url, s.username, v)
        }
        // A refused login stays on the screen until the account changes: with a new one the
        // scan is free to carry on by itself.
        app.remote.accountChanged()
        onClose()
    }, onCancel = onClose)
}

/** The export's state, held by the page: the share menu must lie over the whole page, not inside its scrolling rows. */
class CredentialsExport { var saved by mutableStateOf(false) }

@Composable
fun rememberCredentialsExport() = remember { CredentialsExport() }

/** After a save: "saved as …", with the share menu one tap away. */
@Composable
fun CredentialsExportMenu(export: CredentialsExport) {
    if (!export.saved) return
    val context = LocalContext.current
    val shareTitle = stringResource(R.string.share_export)
    TextMenu(stringResource(R.string.export_saved, Credentials.FILE_NAME), listOf(MenuItem(shareTitle) {
        CredentialsShare.share(context, Credentials.FILE_NAME, "application/json", shareTitle)
    }), onDismiss = { export.saved = false })
}

/** Export (when something is set) and import of the Reader's credentials file. */
@Composable
fun CredentialsRows(app: App, s: Settings, export: CredentialsExport) {
    val context = LocalContext.current
    var message by remember { mutableStateOf("") }
    val notCredentials = stringResource(R.string.credentials_not_a_file)
    val nothingForUs = stringResource(R.string.credentials_nothing, stringResource(R.string.app_name))
    val imported = stringResource(R.string.credentials_imported)
    val importedFrom = stringResource(R.string.credentials_imported_from)
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        message = try {
            val text = CredentialsShare.readText(context, uri)
            // the folder of Reader's Notes, when the file names it: for the notes of the books' highlights
            val notes = Credentials.readNotes(text)
            notes?.let { app.prefs.setNotes(it.url, it.username, it.password) }
            val got = try { Credentials.read(text) } catch (e: Credentials.NothingForUs) { if (notes == null) throw e else null }
            got?.account?.let { a ->
                app.prefs.setLibrary(a.url ?: s.url, a.username ?: s.username, a.password ?: s.password)
                app.remote.accountChanged()
            }
            if (got == null || got.fromFallback) importedFrom else imported
        } catch (e: Credentials.NotCredentials) { notCredentials
        } catch (e: Credentials.NothingForUs) { nothingForUs
        } catch (e: Exception) { e.message?.let { context.getString(R.string.credentials_unreadable, it) } ?: notCredentials }
    }
    // the export: saved where the person chooses, then offered to the share menu
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val cur = app.prefs.settings.value
        export.saved = CredentialsShare.save(context, uri, Credentials.FILE_NAME, Credentials.build(cur.url, cur.username, cur.password, Credentials.Notes(cur.notesUrl, cur.notesUsername, cur.notesPassword)))
    }
    if (s.libraryStarted) TextRow(stringResource(R.string.export_credentials), secondary = stringResource(R.string.export_credentials_hint)) {
        runCatching { save.launch(Credentials.FILE_NAME) }
    }
    TextRow(stringResource(R.string.import_credentials), secondary = message.ifBlank { null }) {
        message = ""
        pick.launch(arrayOf("application/json", "text/plain", "application/octet-stream", "*/*"))
    }
}
