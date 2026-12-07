package energy.ftw.app.about

import android.content.Context
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import energy.ftw.app.BuildConfig
import energy.ftw.app.FooterText
import energy.ftw.app.Group
import energy.ftw.app.GroupedList
import energy.ftw.app.HomeRoute
import energy.ftw.app.LinkRow
import energy.ftw.app.ListRow
import energy.ftw.app.R
import energy.ftw.app.Symbol
import energy.ftw.charts.Theme
import energy.ftw.kit.identity.AboutWords
import energy.ftw.kit.identity.BuildSource
import energy.ftw.kit.identity.CloudWords
import energy.ftw.kit.identity.LicenseText
import energy.ftw.kit.identity.Origin
import energy.ftw.kit.state.AppModel

/**
 * About FTW: this build, earlier open versions, and the license texts the
 * build copied in from the repository root. The iPhone opens it as a sheet
 * with its own stack; Android pushes it, and the pages it opens, onto
 * Settings' stack, so the back gesture walks them as any other page.
 */
@Composable
internal fun AboutView(app: AppModel, open: (HomeRoute) -> Unit) {
    val source = bundledSource()
    val removable = remember(app.home) { canRemove(app) }
    GroupedList {
        item { Group(rows = listOf { Header() }) }
        item {
            Group(
                header = AboutWords.text("This version"),
                footer = source.localNote?.let { { FooterText(it) } },
                rows = listOf(
                    { ListRow(AboutWords.text("Version"), value = source.version) },
                    { ListRow(AboutWords.text("Build"), value = source.build) },
                    {
                        ListRow(AboutWords.text("Commit"), trailing = {
                            SelectionContainer {
                                Text(
                                    source.revisionText,
                                    style = MaterialTheme.typography.bodyLarge.copy(fontFamily = if (source.isLocal) FontFamily.Default else FontFamily.Monospace),
                                    color = Theme.ink2,
                                )
                            }
                        })
                    },
                ),
            )
        }
        item {
            Group(
                header = AboutWords.text("Source code"),
                footer = {
                    FooterText(
                        AboutWords.text(
                            "FTW is free software. You may run, study, change and share it under the GNU AGPL v3 with the two additional permissions in LICENSE. The link gives the complete source of this exact version, at no charge.",
                        ),
                    )
                },
                rows = listOf(
                    {
                        LinkRow(
                            AboutWords.text(if (source.isLocal) "Source code on GitHub" else "Source code of this version"),
                            source.sourceURL,
                            symbol = Symbol.ARCHIVE,
                        )
                    },
                    { LinkRow(AboutWords.text(if (source.isLocal) "License on GitHub" else "License at this commit"), source.licenseURL, symbol = Symbol.OPEN) },
                ),
            )
        }
        item { HelpSection() }
        item {
            Group(
                header = AboutWords.text("Privacy and support"),
                footer = {
                    FooterText(
                        if (app.site?.cloudOn == true) {
                            CloudWords.text(
                                "With FTW Cloud on, Sourceful keeps a copy of your home's readings, signed by your box, to serve this app. Commands travel encrypted between this phone and your box, and Sourceful cannot read them.",
                            )
                        } else {
                            AboutWords.text(
                                "FTW collects nothing about you. Readings and commands travel encrypted between this phone and your box, and Sourceful cannot read them.",
                            )
                        },
                    )
                },
                rows = listOf(
                    if (app.isDemo) null else { { ListRow(CloudWords.text("FTW Cloud"), symbol = Symbol.CLOUD, chevron = true) { open(HomeRoute.CloudSettings) } } },
                    { LinkRow(AboutWords.text("Privacy policy"), Origin.privacyURL(), symbol = Symbol.PRIVACY) },
                    { LinkRow(AboutWords.text("Support"), Origin.supportURL(), symbol = Symbol.QUESTION) },
                ),
            )
        }
        item {
            Group(
                header = AboutWords.text("Licenses"),
                // The iPhone says "None. FTW uses only Apple's own
                // frameworks."; Android's build carries the libraries
                // THIRD-PARTY-NOTICES.txt names.
                footer = {
                    FooterText(
                        AboutWords.text("Third-party code") + ": " +
                            AboutWords.text(
                                "AndroidX, Jetpack Compose, OkHttp and Kotlin's libraries under the Apache License 2.0, and Google Play services for passkeys under Google's own license.",
                            ),
                    )
                },
                rows = LicenseText.Document.entries.map { document ->
                    {
                        ListRow(document.title, subtitle = document.rawValue, chevron = true) { open(HomeRoute.Document(document)) }
                    }
                },
            )
        }
        if (removable) {
            item {
                Group(
                    header = AboutWords.text("This phone"),
                    rows = listOf { ListRow(AboutWords.text("Remove this phone"), titleColor = Theme.alarm, chevron = true) { open(HomeRoute.RemovePhone) } },
                )
            }
        }
    }
}

/**
 * The client notices: who holds the copyright, that there is no warranty,
 * and where the license is.
 */
@Composable
private fun Header() {
    val copyright = AboutWords.text("© 2026 Sourceful Labs AB and contributors.")
    val warranty = AboutWords.text("There is no warranty, to the extent the law allows.")
    Row(
        Modifier.fillMaxWidth().padding(16.dp).clearAndSetSemantics { contentDescription = "FTW. $copyright $warranty" },
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.Top,
    ) {
        // FTW's mark, Planbandet, on its own dark ground in both looks, as
        // the iPhone app's About has it.
        Image(painterResource(R.drawable.ic_mark_small), contentDescription = null, modifier = Modifier.size(52.dp))
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("FTW", style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold), color = Theme.ink)
            Text(copyright, style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp), color = Theme.ink)
            Text(warranty, style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp), color = Theme.ink2)
        }
    }
}

/**
 * A paired phone has something to remove. The demo has not, and its way
 * out is Exit demo. A key that no longer reads counts as one to remove:
 * removing is then the way back (E_VAULT_UNREADABLE).
 */
internal fun canRemove(app: AppModel): Boolean {
    if (app.isDemo) return false
    val enrolled = runCatching { app.vault.isEnrolled }.getOrDefault(true)
    return enrolled || runCatching { app.sites.current() != null }.getOrDefault(true)
}

/**
 * This build, as its APK records it: the version and the build from the
 * build, and the commit the build wrote into `Licenses/REVISION`. Read once
 * per process. The iPhone keeps it beside AboutLink (`BuildSource.bundled`).
 */
@Composable
internal fun bundledSource(): BuildSource {
    val context = LocalContext.current
    return remember { Bundled.source(context) }
}

internal object Bundled {
    private var source: BuildSource? = null

    fun source(context: Context): BuildSource = source ?: BuildSource(
        BuildConfig.VERSION_NAME,
        BuildConfig.VERSION_CODE.toString(),
        asset(context, "REVISION"),
    ).also { source = it }

    /** A file the build copied into `assets/Licenses`, or null when it is missing. */
    fun asset(context: Context, name: String): String? =
        runCatching { context.assets.open("Licenses/$name").use { it.readBytes().decodeToString() } }.getOrNull()
}
