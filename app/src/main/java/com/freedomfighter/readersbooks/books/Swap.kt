package com.freedomfighter.readersbooks.books

import java.util.regex.Matcher

/** A match of [swap] and [eachMatch], read where the one matcher stands. */
class Hit(private val m: Matcher) {
    val value: String get() = m.group()
    val start: Int get() = m.start()
    val end: Int get() = m.end()
    val groupValues: List<String> get() = List(m.groupCount() + 1) { m.group(it) ?: "" }
}

/**
 * Every match replaced by what `with` gives for it, as [Regex.replace] does, with one matcher
 * from the start of the text to its end. Kotlin's own makes a new matcher at every match, and
 * on Android each new matcher copies the whole text: a page of some hundred thousand
 * characters, with a tag every few words, then takes minutes instead of a moment.
 */
inline fun Regex.swap(s: String, with: (Hit) -> String): String {
    val m = toPattern().matcher(s)
    if (!m.find()) return s
    val hit = Hit(m)
    val sb = StringBuilder(s.length + 16)
    var from = 0
    do { sb.append(s, from, m.start()); sb.append(with(hit)); from = m.end() } while (m.find())
    return sb.append(s, from, s.length).toString()
}

/** Every match in turn, as [Regex.findAll] gives them, with one matcher (see [swap]). */
inline fun Regex.eachMatch(s: String, f: (Hit) -> Unit) {
    val m = toPattern().matcher(s)
    val hit = Hit(m)
    while (m.find()) f(hit)
}
