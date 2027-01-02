package app.liverelay.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.liverelay.core.donations.*
import app.liverelay.db.Donation

private fun countLabel(n: Int) = if (n == 1) "1 donation" else Fmt.n(n.toLong()) + " donations"

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun CurrencyPills(total: MoneyTotal) {
    if (!total.foreign) return
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        total.breakdown.forEach { (currency, n) ->
            Text(Donations.money(n, currency), Modifier.glass(18.dp).padding(horizontal = 10.dp, vertical = 4.dp),
                color = C.text, style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable internal fun DonorSummary(d: Donor, modifier: Modifier) {
    BoxWithConstraints(modifier) {
        val valueWidth = maxWidth * .65f
        val stacked = maxWidth < 180.dp || LocalDensity.current.fontScale > 1.15f
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val name: @Composable (Modifier) -> Unit = {
                Text(d.name, it, color = C.text, style = MaterialTheme.typography.titleSmall,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (stacked) {
                name(Modifier.fillMaxWidth())
                Number(d.total.label, 16, Modifier.fillMaxWidth(), C.link)
            } else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                name(Modifier.weight(1f))
                Text(d.total.label, Modifier.widthIn(max = valueWidth), style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold, color = C.link)
            }
            Muted(countLabel(d.count))
            CurrencyPills(d.total)
        }
    }
}

@Composable internal fun DonationHistory(rows: List<Donation>, close: () -> Unit) {
    var selected by remember { mutableStateOf<String?>(null) }
    val current = rows.firstOrNull { it.key == selected }
    if (current != null) {
        DonationDetails(current) { selected = null }
        return
    }
    Sheet("Sociabuzz", close, { Btn("Close", close) }, null) {
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 440.dp)) {
            items(rows, key = { it.key }) { d ->
                Column(Modifier.fillMaxWidth().actionable(onClickLabel = "Details") { selected = d.key }.padding(vertical = 9.dp)) {
                    Text(Donations.money(d.cents, d.currency), color = C.link, style = MaterialTheme.typography.titleMedium)
                    Text(d.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Muted(Fmt.date(d.at))
                }
                Line()
            }
        }
    }
}

@Composable internal fun DonationConversion(d: Donation) {
    if (d.currency == Donations.RM) return
    val page by LocalApp.current.donations.collectAsState()
    val rate = page.book.rate(d)
    val amount = page.book.value(d)
    if (rate != null && amount != null) Muted("≈ " + Donations.money(amount, Donations.RM) +
        " · " + rate.source + " · " + rate.quoted)
    else Muted("MYR conversion pending")
}
