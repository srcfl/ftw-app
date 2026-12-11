package energy.ftw.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import energy.ftw.charts.Haptics
import energy.ftw.charts.Theme
import java.net.URI
import java.net.URISyntaxException

// Android's own: the system's grouped list, as iOS draws `.insetGrouped`
// and Android's own Settings draws its groups. Rows sit on the raised
// colour in one rounded group, a hairline between two rows and nowhere
// else, a header over the group and a footer under it.

/** A page of groups that scrolls, on the ground, as wide as reads well. */
@Composable
internal fun GroupedList(modifier: Modifier = Modifier, content: LazyListScope.() -> Unit) {
    LazyColumn(
        modifier.fillMaxSize().background(Theme.ground),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp - GROUP_GAP),
        horizontalAlignment = Alignment.CenterHorizontally,
        content = content,
    )
}

/**
 * One group: its [header], its [rows] in one rounded block, and its
 * [footer], with the room to the next group under it. A row that is null
 * is left out, with no gap and no hairline; a group that shows nothing
 * leaves no room either.
 */
@Composable
internal fun Group(
    header: String? = null,
    footer: (@Composable ColumnScope.() -> Unit)? = null,
    rows: List<(@Composable () -> Unit)?>,
) {
    val shown = rows.filterNotNull()
    if (header == null && footer == null && shown.isEmpty()) return
    Column(Modifier.widthIn(max = READABLE).fillMaxWidth().padding(bottom = GROUP_GAP)) {
        if (header != null) {
            Text(
                header,
                style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
                color = Theme.ink2,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp).semantics { heading() },
            )
        }
        if (shown.isNotEmpty()) {
            Surface(color = Theme.raised, shape = RoundedCornerShape(GROUP_RADIUS), modifier = Modifier.fillMaxWidth()) {
                Column {
                    shown.forEachIndexed { i, row ->
                        if (i > 0) HorizontalDivider(Modifier.padding(start = 16.dp), thickness = 0.5.dp, color = Theme.hairline)
                        row()
                    }
                }
            }
        }
        if (footer != null) {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                footer()
            }
        }
    }
}

/** A footer's line, in the group's quiet ink. */
@Composable
internal fun FooterText(text: String, color: Color = Theme.ink2, style: TextStyle = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp)) {
    Text(text, style = style, color = color)
}

/**
 * A row: a symbol, its words over a second line, then a value and a
 * chevron when it opens something. [onClick] null is a row that only says.
 */
@Composable
internal fun ListRow(
    title: String,
    modifier: Modifier = Modifier,
    symbol: Symbol? = null,
    subtitle: String? = null,
    value: String? = null,
    titleColor: Color = Theme.ink,
    bold: Boolean = false,
    chevron: Boolean = false,
    enabled: Boolean = true,
    role: Role = Role.Button,
    trailing: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) {
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = ROW_HEIGHT)
            .then(if (onClick != null) Modifier.clickable(enabled = enabled, role = role, onClick = onClick) else Modifier)
            .alpha(if (enabled) 1f else DISABLED)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (symbol != null) {
            Icon(symbol.vector, contentDescription = null, tint = titleColor, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(14.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = if (bold) FontWeight.SemiBold else null), color = titleColor)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp), color = Theme.ink2)
        }
        if (value != null) {
            Spacer(Modifier.width(12.dp))
            Text(value, style = MaterialTheme.typography.bodyLarge, color = Theme.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        trailing?.let {
            Spacer(Modifier.width(12.dp))
            it()
        }
        if (chevron) {
            Spacer(Modifier.width(6.dp))
            Icon(Symbol.CHEVRON.vector, contentDescription = null, tint = Theme.ink3, modifier = Modifier.size(16.dp))
        }
    }
}

/**
 * A row that opens a page on the web, in the phone's browser. Only an
 * `https` address opens, and a phone that cannot open it does nothing, as
 * SwiftUI's `Link` does: a box's release notes may name anything.
 */
@Composable
internal fun LinkRow(title: String, url: String, symbol: Symbol? = null) {
    val uri = LocalUriHandler.current
    ListRow(title, symbol = symbol, trailing = {
        Icon(Symbol.OPEN.vector, contentDescription = null, tint = Theme.ink3, modifier = Modifier.size(16.dp))
    }) { open(uri, url) }
}

/** Opens [url] when it is one this app opens; otherwise, or when the phone cannot, nothing happens. */
internal fun open(uri: UriHandler, url: String) {
    if (!openable(url)) return
    try {
        uri.openUri(url)
    } catch (_: Exception) {
        // No browser, or one that refused: as SwiftUI's Link, nothing.
    }
}

/** An address this app opens: `https`, with a host. */
internal fun openable(url: String): Boolean {
    val u = try {
        URI(url.trim())
    } catch (_: URISyntaxException) {
        return false
    }
    return u.scheme.equals("https", ignoreCase = true) && !u.host.isNullOrEmpty()
}

/** Plain words in a group, as a list's text row. */
@Composable
internal fun TextRow(text: String, color: Color = Theme.ink, style: TextStyle = MaterialTheme.typography.bodyLarge) {
    Text(text, style = style, color = color, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp))
}

/**
 * A switch whose "on" can be seen: on takes the live green, as on iPhone
 * (`OnSwitch`), since an ink track left a switch on looking off.
 */
@Composable
internal fun SwitchRow(
    title: String,
    checked: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    symbol: Symbol? = null,
    subtitle: String? = null,
    onChange: (Boolean) -> Unit,
) {
    // Material's switch plays nothing; the iPhone's plays the system's tap.
    val view = LocalView.current
    ListRow(title, modifier = modifier, symbol = symbol, subtitle = subtitle, enabled = enabled, role = Role.Switch, trailing = {
        Switch(
            checked = checked,
            onCheckedChange = null,
            enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedTrackColor = Theme.live, checkedThumbColor = Color.White, checkedBorderColor = Theme.live,
                uncheckedTrackColor = Theme.hairline, uncheckedThumbColor = Theme.ink2, uncheckedBorderColor = Theme.ink3,
            ),
        )
    }) {
        Haptics.playToggle(view, !checked)
        onChange(!checked)
    }
}

/** The widest a page of rows reads well, as on iPhone. */
internal val READABLE = 640.dp
private val GROUP_GAP = 28.dp
private val GROUP_RADIUS = 22.dp
private val ROW_HEIGHT = 52.dp
private const val DISABLED = 0.45f
