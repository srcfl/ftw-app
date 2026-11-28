package energy.ftw.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import energy.ftw.charts.Theme
import energy.ftw.kit.format.AppWords
import energy.ftw.kit.state.HomeModels
import energy.ftw.shared.Words

/**
 * The price view, which the price over Now's strip and the plan's price
 * row open. A stand-in until the price view lands with the history step
 * (A5): one quiet line. Its words live here and nowhere else, with no
 * test, so the step that brings the view deletes them with it. Replace
 * this file with the port of `appleApp/FTW/UI/PriceView.swift`.
 */
@Suppress("UNUSED_PARAMETER")
@Composable
internal fun PriceView(home: HomeModels) {
    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Text(
            if (AppWords.language == Words.Language.SV) "Priset kommer till Android med historiken." else "The price comes to Android with history.",
            style = MaterialTheme.typography.bodyLarge,
            color = Theme.ink2,
            textAlign = TextAlign.Center,
        )
    }
}
