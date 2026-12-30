@file:Suppress("TooManyFunctions")

package io.bluewallet.blueberry

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.btcmedusa.perseverus.Plan
import com.btcmedusa.perseverus.Purchase
import io.bluewallet.blueberry.parse.formatLocalYmdHm
import io.bluewallet.blueberry.ui.BwColors
import io.bluewallet.blueberry.ui.BwFontFamily
import io.bluewallet.blueberry.ui.Chevron
import io.bluewallet.blueberry.ui.LocalDarkPalette
import io.bluewallet.blueberry.ui.PillButton
import io.bluewallet.blueberry.ui.PlatformModalSheet
import io.bluewallet.blueberry.ui.PlatformSheetHeader
import io.bluewallet.blueberry.ui.ScannableQr
import io.bluewallet.blueberry.ui.TextAction
import io.bluewallet.blueberry.ui.TintedPillButton

private fun tokens(n: Int) = if (n == 1) "1 token" else "$n tokens"

@Composable
internal fun CoinPrivacyControls(
    privacy: CoinPrivacy,
    coins: List<WalletUtxoRow>,
) {
    val hasWork = remember(coins, privacy.reports) { ungradedInputs(coins, privacy.reports.keys).isNotEmpty() }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (privacy.checking) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = BwColors.Accent)
                PrivacyNote("Checking privacy over Tor. This takes about a minute.")
            } else {
                val label = privacy.balance?.let { "Check privacy · ${tokens(it)}" } ?: "Check privacy"
                PillButton(text = label, onClick = { privacy.check(coins) }, enabled = hasWork)
            }
        }
        privacy.message?.let { message ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                PrivacyNote(message.text, Modifier.weight(1f, fill = false))
                if (message.retryable) TextAction(text = "Retry", onClick = { privacy.check(coins) })
            }
        }
    }
}

@Composable
private fun PrivacyNote(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(text = text, modifier = modifier, color = BwColors.InkSecondary, fontFamily = BwFontFamily, fontSize = 13.sp)
}

@Composable
private fun gradeColor(grade: String): Color =
    when (grade.firstOrNull()?.uppercaseChar()) {
        'A', 'B' -> BwColors.Success
        'C', 'D' -> BwColors.Warning
        else -> BwColors.Danger
    }

@Composable
internal fun PrivacyBadge(
    grade: String,
    onClick: () -> Unit,
) {
    val color = gradeColor(grade)
    Box(
        modifier =
            Modifier
                .clip(RoundedCornerShape(12.dp))
                .semantics { contentDescription = "Privacy grade $grade, opens details" }
                .clickable(role = Role.Button, onClick = onClick)
                .padding(8.dp),
    ) {
        Box(
            modifier = Modifier.size(28.dp).clip(RoundedCornerShape(8.dp)).background(color.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            Text(text = grade, color = color, fontFamily = BwFontFamily, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
internal fun CoinPrivacySheets(
    privacy: CoinPrivacy,
    reportKey: String?,
    onCloseReport: () -> Unit,
) {
    val report = reportKey?.let { privacy.reports[it] }
    if (report != null) PrivacySheet("Privacy grade", onCloseReport, startExpanded = true) { ReportBody(report) }
    val buying = privacy.buying
    if (buying != null) PrivacySheet("Buy privacy tokens", privacy::closeBuy) { BuyBody(privacy, buying) }
}

@Composable
private fun PrivacySheet(
    title: String,
    onDismiss: () -> Unit,
    startExpanded: Boolean = false,
    content: @Composable () -> Unit,
) {
    PlatformModalSheet(onDismiss = onDismiss, background = SheetPalette.sheet, dark = LocalDarkPalette.current, startExpanded = startExpanded) { close ->
        Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
            PlatformSheetHeader(title = title, onClose = { close {} }, action = null)
            Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .padding(top = 8.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                content()
            }
        }
    }
}

@Composable
private fun ReportBody(report: SavedPrivacyReport) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        SheetText(report.grade, size = 40.sp, color = gradeColor(report.grade), weight = FontWeight.Bold)
        report.score?.let { score ->
            SheetText(if (report.scoreIsExact) "Score $score/100" else "Score about $score/100 (approximate)", size = 15.sp)
        }
    }
    report.primaryRecommendation?.let {
        SheetCard {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (it.urgency.isNotBlank()) {
                    val kind =
                        when (it.urgency) {
                            "immediate" -> SheetChipKind.Red
                            "soon" -> SheetChipKind.Amber
                            "positive" -> SheetChipKind.Green
                            else -> SheetChipKind.Neutral
                        }
                    SheetChipView(SheetChip(urgencyLabel(it.urgency), kind))
                }
                SheetText(it.headline, size = 16.sp, color = SheetPalette.text, weight = FontWeight.SemiBold)
                SheetText(it.detail, size = 14.sp, color = SheetPalette.soft)
            }
        }
    }
    if (report.findings.isNotEmpty()) SheetSectionHeader("Findings")
    report.findings.forEachIndexed { i, finding ->
        SheetCard {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                SheetText("${i + 1}. ${finding.title}", size = 15.sp, color = SheetPalette.text, weight = FontWeight.SemiBold)
                val severity = finding.severity.lowercase().replaceFirstChar { it.uppercase() }
                val confidence =
                    finding.confidence
                        ?.takeIf { it.isNotBlank() }
                        ?.let { " · $it" }
                        .orEmpty()
                SheetText(severity + confidence, size = 12.sp, weight = FontWeight.SemiBold)
                SheetText(finding.description, size = 14.sp, color = SheetPalette.soft)
                if (finding.recommendation.isNotBlank()) SheetText(finding.recommendation, size = 14.sp, color = SheetPalette.text)
            }
        }
    }
}

@Composable
private fun BuyBody(
    privacy: CoinPrivacy,
    state: BuyState,
) {
    val purchase = state.purchase
    if (purchase != null) {
        InvoiceBody(purchase, state.busy)
        return
    }
    SheetText("This check needs ${tokens(state.needed)}. Pay over Lightning.", size = 15.sp, color = SheetPalette.soft)
    state.error?.let { SheetText(it, size = 14.sp, color = SheetPalette.amber) }
    if (state.busy) {
        Waiting("Creating invoice…")
    } else {
        SheetCard {
            PRIVACY_PLANS.forEach { plan -> PlanRow(plan) { privacy.buy(plan) } }
        }
    }
}

@Composable
private fun PlanRow(
    plan: Plan,
    onClick: () -> Unit,
) {
    val detail =
        when (plan) {
            Plan.TRIAL -> "1 token"
            Plan.DEV -> "100 cheap tokens for testing"
            else -> "100 tokens"
        }
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            SheetText(planName(plan), size = 16.sp, color = SheetPalette.text, weight = FontWeight.SemiBold)
            SheetText(detail, size = 14.sp)
        }
        Chevron()
    }
}

@Composable
private fun InvoiceBody(
    purchase: Purchase,
    redeeming: Boolean,
) {
    val clipboard = LocalClipboardManager.current
    val uri = LocalUriHandler.current
    val link = "lightning:${purchase.paymentRequest}"
    var copied by remember(link) { mutableStateOf(false) }
    var noWallet by remember(link) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ScannableQr(data = link, contentDescription = "Lightning invoice QR code", modifier = Modifier.size(240.dp))
        val amount = purchase.amountSat?.let { "${txGroupDigits(it.toLong())} sats · " }.orEmpty()
        SheetText(amount + tokens(purchase.tokens.toInt()), size = 16.sp, color = SheetPalette.text, weight = FontWeight.SemiBold)
        purchase.expiresAt?.let { SheetText("Expires ${formatLocalYmdHm(it.toLong())}") }
        Waiting(if (redeeming) "Paid. Adding tokens…" else "Waiting for payment…")
    }
    if (noWallet) SheetText("No Lightning wallet found. Copy the invoice instead.", size = 14.sp, color = SheetPalette.amber)
    TintedPillButton(
        text = if (copied) "Copied" else "Copy",
        onClick = {
            clipboard.setText(AnnotatedString(purchase.paymentRequest))
            copied = true
        },
        modifier = Modifier.fillMaxWidth(),
    )
    TintedPillButton(
        text = "Open in wallet",
        onClick = { noWallet = runCatching { uri.openUri(link) }.isFailure },
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun Waiting(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = SheetPalette.accent)
        SheetText(text, size = 14.sp)
    }
}
