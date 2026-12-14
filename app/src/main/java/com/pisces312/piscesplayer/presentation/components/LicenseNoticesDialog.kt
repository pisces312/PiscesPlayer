package com.pisces312.piscesplayer.presentation.components

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import com.pisces312.piscesplayer.R
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal enum class LicenseNotice(
    @StringRes val title: Int,
    val asset: String? = null,
) {
    APPLICATION(R.string.about_license_application, "LICENSE"),
    THIRD_PARTY(R.string.about_license_third_party),
    RUNTIME(R.string.about_license_runtime, "licenses/runtime-libraries.tsv"),
    CLASSICAL(R.string.about_license_classical),
    FONTS(R.string.about_license_fonts, "licenses/OFL.txt"),
    ONNX_RUNTIME(R.string.about_license_onnx, "licenses/ONNX-Runtime-LICENSE.txt"),
    ONNX_NOTICES(R.string.about_license_onnx_notices, "licenses/ONNX-Runtime-ThirdPartyNotices.txt"),
    LAME(R.string.about_license_lame, "licenses/LAME-COPYING.txt"),
    GIANTMIDI(R.string.about_license_giantmidi, "licenses/GiantMIDI-Piano.txt"),
    TRANSKUN(R.string.about_license_transkun, "licenses/Transkun.txt"),
    DICTIONARY(R.string.about_license_dictionary, "licenses/Kuromoji-LICENSE.txt"),
    DICTIONARY_NOTICES(R.string.about_license_dictionary_notices, "licenses/Kuromoji-NOTICE.txt"),
}

private const val CLASSICAL_CREDITS_URL =
    "https://github.com/pisces312/sound-toolkit/blob/assets-classical-v1/release-assets/CLASSICAL_LICENSES.md"

private val noticeUrlPattern = Regex("https?://[^\\s<>)]+")

@Composable
internal fun LicenseNoticesDialog(onClose: () -> Unit, initialNotice: LicenseNotice? = null) {
    var notice by rememberSaveable(initialNotice) { mutableStateOf(initialNotice) }
    val current = notice
    AlertDialog(
        onDismissRequest = { if (current != null && initialNotice == null) notice = null else onClose() },
        title = { Text(stringResource(current?.title ?: R.string.about_link_license_title)) },
        text = {
            if (current == null) {
                LazyColumn(Modifier.heightIn(max = 440.dp)) {
                    items(LicenseNotice.entries) { entry ->
                        ListItem(
                            headlineContent = { Text(stringResource(entry.title)) },
                            modifier = Modifier.clickable { notice = entry },
                        )
                    }
                }
            } else {
                key(current) { LicenseNoticeContent(current) }
            }
        },
        dismissButton = {
            if (current != null && initialNotice == null) {
                TextButton(onClick = { notice = null }) { Text(stringResource(R.string.auth_cd_back)) }
            }
        },
        confirmButton = {
            TextButton(onClick = onClose) { Text(stringResource(android.R.string.ok)) }
        },
    )
}

@Composable
internal fun ClassicalLicenseButton() {
    var showLicenses by rememberSaveable { mutableStateOf(false) }
    TextButton(onClick = { showLicenses = true }) { Text(stringResource(R.string.about_license_source)) }
    if (showLicenses) {
        LicenseNoticesDialog(onClose = { showLicenses = false }, initialNotice = LicenseNotice.CLASSICAL)
    }
}

@Composable
private fun LicenseNoticeContent(notice: LicenseNotice) {
    val context = LocalContext.current
    val lines by produceState<List<String>?>(null, notice) {
        value = withContext(Dispatchers.IO) {
            try {
                val input = if (notice == LicenseNotice.THIRD_PARTY) {
                    context.resources.openRawResource(R.raw.third_party_notices)
                } else {
                    notice.asset?.let(context.assets::open)
                }
                input?.bufferedReader()?.use { it.readLines() }.orEmpty()
            } catch (_: IOException) {
                emptyList()
            }
        }
    }
    val content = lines
    SelectionContainer {
        LazyColumn(Modifier.heightIn(max = 440.dp)) {
            when {
                notice == LicenseNotice.CLASSICAL -> item {
                    NoticeLine(stringResource(R.string.about_license_classical_summary))
                    NoticeLink(stringResource(R.string.about_license_classical_credits), CLASSICAL_CREDITS_URL)
                }
                content == null -> item { Text(stringResource(R.string.presentation_batch_d_loading)) }
                content.isEmpty() -> item { Text(stringResource(R.string.about_license_read_failed)) }
                notice == LicenseNotice.RUNTIME -> items(content) { row ->
                    val fields = row.split('\t')
                    Text(fields.first(), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
                    fields.drop(1).chunked(2).forEach { license -> NoticeLink(license.first(), license.getOrNull(1)) }
                }
                else -> items(content) { line -> NoticeLine(line) }
            }
        }
    }
}

@Composable
private fun NoticeLine(line: String) {
    val linkStyle = TextLinkStyles(style = SpanStyle(color = MaterialTheme.colorScheme.primary))
    val heading = line.startsWith("# ") || line.startsWith("## ")
    Text(
        buildAnnotatedString {
            val text = if (heading) line.substringAfter(' ') else line
            var offset = 0
            noticeUrlPattern.findAll(text).forEach { match ->
                append(text.substring(offset, match.range.first))
                withLink(LinkAnnotation.Url(match.value, linkStyle)) { append(match.value) }
                offset = match.range.last + 1
            }
            append(text.substring(offset))
        },
        style = if (heading) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodySmall,
    )
}

@Composable
private fun NoticeLink(label: String, url: String?) {
    val linkStyle = TextLinkStyles(style = SpanStyle(color = MaterialTheme.colorScheme.primary))
    Text(
        buildAnnotatedString {
            if (url.isNullOrBlank()) append(label)
            else withLink(LinkAnnotation.Url(url, linkStyle)) { append(label) }
        },
        style = MaterialTheme.typography.bodySmall,
    )
}
