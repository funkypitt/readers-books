package com.freedomfighter.readersbooks.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import com.freedomfighter.readersbooks.App
import com.freedomfighter.readersbooks.data.Settings
import com.freedomfighter.readersbooks.remote.FrontPage
import com.freedomfighter.readersbooks.remote.RemoteBook
import kotlinx.coroutines.delay

/** A headline of the newsstand: the face of the printed page, whatever face the lists are in. */
@Composable
private fun Headline(text: String, size: TextUnit, bold: Boolean, maxLines: Int, modifier: Modifier = Modifier) {
    BasicText(text, modifier, maxLines = maxLines, overflow = TextOverflow.Ellipsis,
        style = TextStyle(color = LocalColors.current.fg, fontFamily = LiterataFamily, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
            fontSize = size, lineHeight = size * 1.22f, textAlign = TextAlign.Start))
}

/** A picture of a front page, cropped to the frame it is given; the frame stays grey until the picture is there. */
@Composable
private fun FrontPicture(app: App, page: FrontPage, which: String, modifier: Modifier) {
    var bmp by remember(page.key, which) { mutableStateOf(app.fronts.peekPicture(page, which)) }
    LaunchedEffect(page.key, which) { if (bmp == null) bmp = app.fronts.picture(page, which) }
    Box(modifier.clip(RoundedCornerShape(6.dp)).background(LocalColors.current.rule)) {
        bmp?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
    }
}

/**
 * An issue on the newsstand: the periodical's name as a masthead, a line under it (the date,
 * whether it is on the phone), then its front page — its cover when it has one, else the
 * picture of its longest article, wide; and the headlines of its three longest articles, each
 * beside its picture. A tap on a headline or on its picture opens the issue at that article
 * (`onArticle`: its headline, the path of its page in the issue when it is known); anywhere
 * else, the card's own tap. The front page is read on the drive the first time the card is seen
 * (not while the list flies past), then kept on the phone; until then, and when the drive will
 * not say, the card is the masthead and its line.
 */
@Composable
fun IssueCard(app: App, s: Settings, b: RemoteBook, masthead: String, line: String, onClick: () -> Unit, onLongPress: () -> Unit, onArticle: (headline: String, path: String?) -> Unit) {
    val typo = LocalTypo.current
    val page by produceState(app.fronts.peek(b), b.ref, b.size, b.modified) {
        if (value == null) { delay(300); value = app.fronts.page(s, b) }
    }
    val interaction = remember { MutableInteractionSource() }
    Column(Modifier.fillMaxWidth().tileCard(rowSurface(interaction), vertical = 6.dp).pressable(onClick = onClick, onLongPress = onLongPress, interactionSource = interaction)
        .padding(horizontal = rowInset(), vertical = rowPadV * 0.8f)) {
        Headline(masthead, typo.tile * 0.95f, bold = true, maxLines = 2)
        if (line.isNotEmpty()) Small(line, maxLines = 1, align = TextAlign.Start)
        page?.let { p ->
            if (p.cover) {
                Spacer(Modifier.height(12.dp))
                FrontPicture(app, p, "c", Modifier.fillMaxWidth(0.6f).widthIn(max = 320.dp).aspectRatio(0.76f))
            }
            p.titles.forEachIndexed { i, title ->
                val picture = p.pictures.getOrNull(i) == true
                // the article's own tap; the card's surface answers it as it answers its own
                val article = Modifier.pressable(onClick = { onArticle(title, p.paths.getOrNull(i)?.ifEmpty { null }) }, onLongPress = onLongPress, interactionSource = interaction)
                if (i == 0 && !p.cover) {
                    // the longest article leads: its picture wide, its headline under it
                    Spacer(Modifier.height(12.dp))
                    Column(article) {
                        if (picture) { FrontPicture(app, p, "0", Modifier.fillMaxWidth().widthIn(max = 620.dp).aspectRatio(16f / 9f)); Spacer(Modifier.height(10.dp)) }
                        Headline(title, typo.title, bold = true, maxLines = 4, modifier = Modifier.fillMaxWidth())
                    }
                } else {
                    // the space between two headlines belongs to the one under it: no gap to miss
                    Row(article.padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (picture) { FrontPicture(app, p, "$i", Modifier.size(92.dp, 69.dp)); Spacer(Modifier.width(14.dp)) }
                        Headline(title, typo.small * 1.18f, bold = false, maxLines = 3, modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
    if (!LocalColors.current.tiles) Rule(Modifier.padding(horizontal = rowPadH))
}
