package com.freedomfighter.readersbooks

import android.app.Application
import com.freedomfighter.readersbooks.books.Library
import com.freedomfighter.readersbooks.data.CredentialsShare
import com.freedomfighter.readersbooks.data.Prefs
import com.freedomfighter.readersbooks.remote.Downloads
import com.freedomfighter.readersbooks.remote.Following
import com.freedomfighter.readersbooks.remote.FrontStore
import com.freedomfighter.readersbooks.remote.HighlightSync
import com.freedomfighter.readersbooks.remote.RemoteLibrary

class App : Application() {
    // lazy: the content provider can be queried before Application.onCreate has run
    val prefs: Prefs by lazy { Prefs(this) }
    val library: Library by lazy { Library(this) }
    val remote: RemoteLibrary by lazy { RemoteLibrary(this) }
    val highlights: HighlightSync by lazy { HighlightSync(this) }
    val downloads: Downloads by lazy { Downloads(this) }
    val following: Following by lazy { Following(this) }
    val fronts: FrontStore by lazy { FrontStore(this) }
    override fun onCreate() {
        super.onCreate(); prefs; library; CredentialsShare.cleanUp(this)
        library.onRemoved = { highlights.forget(it); following.removed(it) }
        library.onMoved = { from, to -> highlights.adopt(from, to) }
        highlights.shelf()
    }
}
