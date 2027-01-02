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
import app.liverelay.core.store.Person
import app.liverelay.db.Donation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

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

@Composable internal fun ViewerDonations(user: String) {
    val page by LocalApp.current.donations.collectAsState()
    val rows = remember(page, user) { page.linked(user) }
    if (rows.isEmpty()) return
    val total = remember(rows, page.book) { page.book.total(rows) }
    var show by remember(user) { mutableStateOf(false) }
    Column(Modifier.padding(top = 8.dp)) {
        Head("Sociabuzz", Icons.HeartFull, Hue.PINK) { TextBtn("View all", { show = true }, more = true) }
        Column(Modifier.fillMaxWidth().glass(cardRadius).padding(13.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Number(total.label, 22, Modifier.weight(1f), C.link)
                Muted(countLabel(rows.size))
            }
            CurrencyPills(total)
        }
    }
    if (show) DonationHistory(rows) { show = false }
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

@Composable internal fun LinkViewer(d: Donation) {
    val app = LocalApp.current
    val page by app.donations.collectAsState()
    val linked = page.book.links[d.key]
    val rate = page.book.rate(d)
    if (d.currency != Donations.RM) {
        val amount = page.book.value(d)
        if (rate != null && amount != null) Muted("≈ " + Donations.money(amount, Donations.RM) +
            " · " + rate.source + " · " + rate.quoted)
        else Muted("MYR conversion pending")
    }
    var choosing by remember(d.key) { mutableStateOf(false) }
    var selected by remember(d.key) { mutableStateOf<Person?>(null) }
    if (linked != null) {
        val who by produceState<String?>(null, linked) {
            value = withContext(Dispatchers.IO) { app.production.store.person(linked)?.person?.let { it.handle?.let { h -> "@$h" } ?: it.displayName } }
        }
        TextBtn("Unlink viewer · " + (who ?: linked), { choosing = true })
        if (choosing) Ask("Unlink viewer?", "Remove this donation from the viewer profile? The donation stays in Sociabuzz.",
            "Unlink", onNo = { choosing = false }) { app.linkDonation(d, null) }
        return
    }
    TextBtn("Link to viewer", { choosing = true }, more = true)
    if (!choosing) return
    val viewer = selected
    if (viewer != null) {
        val handle = viewer.handle?.let { "@$it" } ?: viewer.userId
        Ask("Link this donation?", d.name + " · " + Donations.money(d.cents, d.currency) +
            "\n\n" + viewer.displayName + " · " + handle +
            "\n\nOnly this transaction will appear on this profile. Paired devices will see the link.",
            "Link", onNo = { selected = null }) { app.linkDonation(d, viewer.userId); choosing = false }
        return
    }
    val people by produceState<List<Person>?>(null) {
        value = withContext(Dispatchers.IO) { app.production.store.people() }
    }
    var search by remember { mutableStateOf("") }
    val matches = remember(people, search) {
        val query = search.trim().removePrefix("@")
        people.orEmpty().filter { it.displayName.contains(query, true) || it.handle.orEmpty().contains(query, true) || it.userId == query }
    }
    val close = { choosing = false }
    Sheet("Link to viewer", close, { TextBtn("Cancel", close) }, null) {
        Column {
            SearchField(search, "Name or @username", Modifier.fillMaxWidth()) { search = it }
            if (matches.isEmpty()) Muted(if (people == null) "Loading…" else "No saved viewer found")
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 320.dp)) {
                items(matches, key = { it.userId }) { person ->
                    Column(Modifier.fillMaxWidth().actionable(onClickLabel = "Select viewer") { selected = person }.padding(vertical = 10.dp)) {
                        Text(person.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Muted(person.handle?.let { "@$it" } ?: person.userId)
                    }
                }
            }
        }
    }
}
