package com.nodedev.textee

import android.telephony.SmsMessage
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Links can be tapped in normal chats, and are crossed out and dead in suspicious ones. */
private fun withLinks(s: String, safe: Boolean): AnnotatedString = buildAnnotatedString {
    append(s)
    Classify.links(s).forEach { (r, url) ->
        val end = r.first + url.length
        if (safe) addLink(LinkAnnotation.Url(if (url.startsWith("http", true)) url else "http://$url", TextLinkStyles(SpanStyle(textDecoration = TextDecoration.Underline))), r.first, end)
        else addStyle(SpanStyle(textDecoration = TextDecoration.LineThrough, color = Soft), r.first, end)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ChatScreen(vm: Vm, s: Screen.Chat) {
    val c = LocalContext.current
    val msgs = vm.msgs
    val address = s.address.ifBlank { msgs?.firstOrNull { it.address.isNotBlank() }?.address ?: "" }
    val convos = vm.convos
    val person by produceState<Person?>(null, address, convos) { value = withContext(Dispatchers.IO) { Sms.person(c, address) } }
    val reasons by produceState(emptyList<String>(), address, msgs, convos) {
        val last = msgs?.lastOrNull { !it.out }?.body
        value = if (last == null) emptyList() else withContext(Dispatchers.IO) { Sms.scamReasons(c, address, last) }
    }
    val spam = convos?.firstOrNull { it.thread == s.thread }?.tab == Tab.SPAM
    val title = person?.name ?: address
    var menu by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf<Msg?>(null) }
    val list = rememberLazyListState()
    val rows = remember(msgs) { msgs.orEmpty().asReversed() }
    LaunchedEffect(rows.firstOrNull()?.key) { if (rows.isNotEmpty() && (rows[0].out || list.firstVisibleItemIndex < 3)) list.scrollToItem(0) }

    Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(bottomStart = 24.dp, bottomEnd = 24.dp)).background(Panel).statusBarsPadding().padding(8.dp, 10.dp), verticalAlignment = Alignment.CenterVertically) {
            RoundIcon(R.drawable.ic_back, "Back to inbox") { vm.go(Screen.Inbox) }
            Face(title, Classify.key(address), person?.photo, 44.dp)
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(title, fontWeight = FontWeight.ExtraBold, fontSize = 19.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(if (person != null) address else "Not in your contacts", color = Soft, fontSize = 13.sp)
            }
            Box {
                RoundIcon(R.drawable.ic_more, "Chat options") { menu = true }
                DropdownMenu(menu, { menu = false }) { ConvoMenu(vm, s.thread, address, spam, { menu = false }) { deleting = true } }
            }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), list, PaddingValues(16.dp, 12.dp), reverseLayout = true) {
            itemsIndexed(rows, key = { _, m -> m.key }) { i, m ->
                val older = rows.getOrNull(i + 1)
                val newer = rows.getOrNull(i - 1)
                Column(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalAlignment = if (m.out) Alignment.End else Alignment.Start) {
                    if (older == null || dayName(older.date) != dayName(m.date))
                        Text(dayName(m.date), Modifier.align(Alignment.CenterHorizontally).padding(vertical = 12.dp), color = Soft, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    val shape = if (m.out) RoundedCornerShape(22.dp, 22.dp, 6.dp, 22.dp) else RoundedCornerShape(22.dp, 22.dp, 22.dp, 6.dp)
                    Box {
                        Column(Modifier.widthIn(max = 290.dp).clip(shape).then(if (m.out) Modifier.background(Neon) else Modifier.background(Raised)).combinedClickable(onLongClick = { picked = m }) { if (m.state == Msg.State.FAILED) picked = m }) {
                            m.images.forEach { u -> rememberPicture(u, 900)?.let { Image(it, "Picture", Modifier.widthIn(max = 290.dp)) } ?: Text("Picture", Modifier.padding(16.dp, 11.dp), color = Soft) }
                            val body = m.body.ifBlank { if (m.images.isEmpty()) (if (m.otherFiles > 0) "This message has a file TEXTEE can't show yet" else "Empty message") else "" }
                            if (body.isNotEmpty()) Text(remember(body, reasons) { withLinks(body, m.out || (reasons.isEmpty() && !spam)) }, Modifier.padding(16.dp, 11.dp), color = if (m.out) OnNeon else Ink, fontSize = 16.sp, lineHeight = 22.sp)
                        }
                        DropdownMenu(picked == m, { picked = null }) {
                            if (m.state == Msg.State.FAILED && !m.mms) DropdownMenuItem({ Text("Try again") }, { picked = null; vm.act { Sms.retry(it, m, vm.sub) } })
                            Classify.code(m.body)?.let { code -> DropdownMenuItem({ Text("Copy code $code") }, { picked = null; copyText(c, code) }) }
                            if (m.body.isNotBlank()) DropdownMenuItem({ Text("Copy text") }, { picked = null; copyText(c, m.body) })
                            DropdownMenuItem({ Text("Delete message") }, { picked = null; vm.act { Sms.delete(it, m) } })
                        }
                    }
                    val status = when (m.state) {
                        Msg.State.FAILED -> "Not sent. Tap to try again"
                        Msg.State.SENDING -> "Sending"
                        Msg.State.DELIVERED -> "Delivered ${clock(m.date)}"
                        Msg.State.SENT -> "Sent ${clock(m.date)}"
                        Msg.State.NONE -> clock(m.date)
                    }
                    if (m.state == Msg.State.FAILED || m.state == Msg.State.SENDING || newer == null || newer.out != m.out || newer.date - m.date > 600_000)
                        Text(status, Modifier.padding(8.dp, 4.dp), color = if (m.state == Msg.State.FAILED) MaterialTheme.colorScheme.error else Soft, fontSize = 13.sp)
                }
            }
            if (msgs != null && msgs.isEmpty()) item { Text("Say hello to $title", Modifier.fillMaxWidth().padding(20.dp), color = Soft) }
        }
        if (reasons.isNotEmpty()) Column(Modifier.fillMaxWidth().padding(12.dp, 6.dp).clip(RoundedCornerShape(24.dp, 24.dp, 24.dp, 8.dp)).background(Warn).padding(18.dp, 16.dp, 18.dp, 6.dp)) {
            Text("This looks like a scam", fontWeight = FontWeight.ExtraBold, fontSize = 20.sp)
            reasons.forEach { Text("• $it", Modifier.padding(top = 6.dp), fontSize = 15.sp, lineHeight = 20.sp) }
            Row {
                TextButton({ vm.act("Blocked") { Sms.block(it, address) }; vm.go(Screen.Inbox) }) { Text("Block", color = Ink, fontWeight = FontWeight.Bold) }
                TextButton({ vm.act("Moved out of Spam") { Sms.setSpam(it, address, false) } }) { Text("This is not spam", color = Ink) }
            }
        }
        if (address.isNotBlank() && (Classify.isPerson(address) || address.none { it.isLetter() })) Composer(vm, s.thread, address)
        else if (address.isNotBlank()) Text("You can't reply to this sender.", Modifier.fillMaxWidth().padding(20.dp), color = Soft)
    }
    if (deleting) ConfirmDelete(title, { deleting = false }) { vm.act { Sms.deleteThread(it, s.thread) }; vm.go(Screen.Inbox) }
}

@Composable
private fun Composer(vm: Vm, thread: Long, address: String) {
    val text = vm.drafts[thread] ?: ""
    val length = remember(text) { SmsMessage.calculateLength(text, false) }
    fun send() {
        val t = text.trim()
        if (t.isEmpty()) return
        val sub = vm.sub
        vm.drafts.remove(thread)
        vm.act { Sms.send(it, address, t, sub) }
    }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)).background(Panel).padding(12.dp, 10.dp)) {
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (vm.sims.size > 1) {
                val i = vm.sims.indexOfFirst { it.id == vm.sub }.coerceAtLeast(0)
                Box(Modifier.height(50.dp).clip(RoundedCornerShape(25.dp)).background(Raised).clickable(onClickLabel = "Change SIM") { vm.sub = vm.sims[(i + 1) % vm.sims.size].id }.padding(horizontal = 14.dp), Alignment.Center) {
                    Text(vm.sims[i].label, color = Mint, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                }
            }
            Field(text, { vm.drafts[thread] = it }, "Text message", Modifier.weight(1f), lines = 6)
            Box(Modifier.size(50.dp).clip(RoundedCornerShape(25.dp, 25.dp, 6.dp, 25.dp)).background(Neon).clickable(onClickLabel = "Send") { send() }, Alignment.Center) {
                Icon(painterResource(R.drawable.ic_send), "Send", tint = OnNeon, modifier = Modifier.size(24.dp))
            }
        }
        if (text.length > 100 || length[0] > 1 || (text.isNotEmpty() && length[3] == SmsMessage.ENCODING_16BIT))
            Text("${length[2]} characters left, ${length[0]} SMS", Modifier.align(Alignment.CenterHorizontally).padding(top = 6.dp), color = Soft, fontSize = 13.sp)
    }
}
