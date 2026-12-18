package com.gursoft.vidcat.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gursoft.vidcat.Pro
import com.gursoft.vidcat.ProPlan
import com.gursoft.vidcat.platform.Platform
import com.gursoft.vidcat.res.Res
import com.gursoft.vidcat.res.logo
import com.gursoft.vidcat.t
import org.jetbrains.compose.resources.painterResource

private object PaywallColors {
    val Top = Color(0xFFFFF6DE)
    val Bottom = Color(0xFFFDEDC4)
    val Ink = Color(0xFF1D2A26)
    val Muted = Color(0xFF7A7F78)
    val Green = Color(0xFF1C6B4A)
    val Check = Color(0xFF1E9150)
    val Bubble = Color(0xFFFCEFCB)
    val Honey = Color(0xFFF0A93A)
    val HoneyLight = Color(0xFFF8D06E)
    val Price = Color(0xFFC98A16)
    val CloseBg = Color(0xFFEFE6CF)
    val Line = Color(0xFFE9E1CC)
}

private data class Perk(val emoji: String, val tr: String, val en: String)

private val perks = listOf(
    Perk("💧", "Filigransız dışa aktarma", "Export without watermark"),
    Perk("📁", "Sınırsız proje", "Unlimited projects"),
    Perk("🎞️", "Sınırsız video katmanı", "Unlimited video layers"),
    Perk("✨", "37 Pro geçiş efekti", "37 Pro transitions"),
    Perk("🟩", "Yeşil ekran", "Green screen"),
    Perk("🎬", "2K ve 4K, 60 fps dışa aktarma", "2K and 4K, 60 fps export"),
    Perk("💎", "En yüksek kalite", "Highest quality"),
    Perk("🎙️", "Ses efektleri: robot, radyo, yankı, salon", "Voice effects: robot, radio, echo, hall"),
    Perk("🎨", "12 premium filtre", "12 premium filters"),
    Perk("💫", "6 Pro animasyon", "6 Pro animations"),
    Perk("⏪", "Ters oynatma", "Play in reverse"),
)

/** Full-screen VidCat Pro offer. Shown over everything while [Pro.paywallOpen] is true. */
@Composable
fun Paywall(platform: Platform) {
    var plan by remember { mutableStateOf(ProPlan.Yearly) }
    val close = { if (!Pro.busy) Pro.paywallOpen = false }

    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(PaywallColors.Top, PaywallColors.Bottom)))
            // Swallow touches so nothing underneath reacts.
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = {})
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 20.dp, top = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(44.dp).clip(CircleShape).background(PaywallColors.CloseBg)
                        .clickable(role = Role.Button, onClick = close),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Rounded.Close, t("Kapat", "Close"), tint = PaywallColors.Ink, modifier = Modifier.size(24.dp)) }
                Spacer(Modifier.weight(1f))
                Text(
                    t("Geri yükle", "Restore"),
                    style = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Bold, color = PaywallColors.Green),
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(enabled = !Pro.busy, role = Role.Button) { Pro.restore() }.padding(8.dp),
                )
            }

            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Image(painterResource(Res.drawable.logo), contentDescription = null, modifier = Modifier.height(72.dp).padding(top = 4.dp))
                Text(
                    "VidCat Pro",
                    style = TextStyle(fontSize = 34.sp, fontWeight = FontWeight.Black, color = PaywallColors.Ink),
                    modifier = Modifier.padding(top = 6.dp),
                )
                Text(
                    t("Filigransız, sınırsız yaratıcılık.", "No watermark, no limits."),
                    style = TextStyle(fontSize = 16.sp, color = PaywallColors.Muted),
                    modifier = Modifier.padding(top = 4.dp, bottom = 18.dp),
                )

                Column(
                    Modifier.fillMaxWidth()
                        .shadow(10.dp, RoundedCornerShape(26.dp), ambientColor = Color(0x33C9A24A), spotColor = Color(0x33C9A24A))
                        .clip(RoundedCornerShape(26.dp)).background(Color.White)
                        .padding(horizontal = 18.dp, vertical = 10.dp),
                ) {
                    perks.forEach { p ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(42.dp).clip(CircleShape).background(PaywallColors.Bubble), contentAlignment = Alignment.Center) {
                                Text(p.emoji, fontSize = 20.sp)
                            }
                            Text(
                                t(p.tr, p.en),
                                style = TextStyle(fontSize = 16.sp, color = PaywallColors.Ink),
                                modifier = Modifier.weight(1f).padding(horizontal = 14.dp),
                            )
                            Icon(Icons.Rounded.Check, null, tint = PaywallColors.Check, modifier = Modifier.size(26.dp))
                        }
                    }
                }

                Spacer(Modifier.height(18.dp))
                PlanCard(ProPlan.Yearly, plan == ProPlan.Yearly, t("Yıllık", "Yearly"), t("%16 tasarruf", "Save 16%"), PaywallColors.Check, t("/ yıl", "/ year")) { plan = it }
                Spacer(Modifier.height(12.dp))
                PlanCard(ProPlan.Monthly, plan == ProPlan.Monthly, t("Aylık", "Monthly"), t("İstediğin zaman iptal", "Cancel anytime"), PaywallColors.Muted, t("/ ay", "/ month")) { plan = it }
                Spacer(Modifier.height(12.dp))
                PlanCard(ProPlan.Lifetime, plan == ProPlan.Lifetime, t("Ömür boyu", "Lifetime"), t("Tek seferlik ödeme", "Pay once"), PaywallColors.Muted, "") { plan = it }

                Pro.notice?.let {
                    Text(
                        it, textAlign = TextAlign.Center,
                        style = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = PaywallColors.Green),
                        modifier = Modifier.fillMaxWidth().padding(top = 14.dp),
                    )
                }

                Text(
                    t(
                        "Abonelikler, dönem bitmeden en az 24 saat önce iptal edilmezse otomatik olarak yenilenir. Ödeme ${platform.storeName} hesabından alınır. Aboneliği hesap ayarlarından yönetebilir ve iptal edebilirsin. Ömür boyu paket tek seferlik ödemedir.",
                        "Subscriptions renew automatically unless cancelled at least 24 hours before the period ends. Payment is charged to your ${platform.storeName} account. Manage or cancel in your account settings. Lifetime is a one-time payment.",
                    ),
                    textAlign = TextAlign.Center,
                    style = TextStyle(fontSize = 11.sp, lineHeight = 15.sp, color = PaywallColors.Muted),
                    modifier = Modifier.padding(top = 16.dp),
                )
                Row(Modifier.padding(top = 6.dp, bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    LegalLink(t("Kullanım Koşulları", "Terms of Use")) { platform.openUrl("https://www.apple.com/legal/internet-services/itunes/dev/stdeula/") }
                    LegalLink(t("Gizlilik Politikası", "Privacy Policy")) { platform.openUrl("https://www.gursoft.com") }
                }
            }

            Box(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 12.dp).height(62.dp)
                    .shadow(8.dp, RoundedCornerShape(31.dp), ambientColor = Color(0x55E0A030), spotColor = Color(0x55E0A030))
                    .clip(RoundedCornerShape(31.dp))
                    .background(Brush.verticalGradient(listOf(PaywallColors.HoneyLight, PaywallColors.Honey)))
                    .clickable(enabled = !Pro.busy, role = Role.Button) { Pro.buy(plan) },
                contentAlignment = Alignment.Center,
            ) {
                if (Pro.busy) {
                    CircularProgressIndicator(color = PaywallColors.Green, strokeWidth = 3.dp, modifier = Modifier.size(28.dp))
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("👑", fontSize = 22.sp)
                        Spacer(Modifier.width(10.dp))
                        Text(t("Pro'ya Geç", "Go Pro"), style = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.Black, color = PaywallColors.Green))
                    }
                }
            }
        }
    }
}

@Composable
private fun PlanCard(plan: ProPlan, selected: Boolean, title: String, note: String, noteColor: Color, per: String, onSelect: (ProPlan) -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(Color.White)
            .border(if (selected) 3.dp else 1.5.dp, if (selected) PaywallColors.Honey else PaywallColors.Line, RoundedCornerShape(24.dp))
            .selectable(selected = selected, role = Role.RadioButton) { onSelect(plan) }
            .padding(horizontal = 18.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(28.dp).clip(CircleShape)
                .border(2.5.dp, if (selected) PaywallColors.Honey else Color(0xFFCFC6AE), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) Box(Modifier.size(16.dp).clip(CircleShape).background(PaywallColors.Honey))
        }
        Column(Modifier.weight(1f).padding(start = 16.dp)) {
            Text(title, style = TextStyle(fontSize = 21.sp, fontWeight = FontWeight.Black, color = PaywallColors.Ink))
            Text(note, style = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = noteColor))
        }
        Text(
            if (per.isEmpty()) Pro.price(plan) else "${Pro.price(plan)} $per",
            style = TextStyle(fontSize = 19.sp, fontWeight = FontWeight.Black, color = PaywallColors.Price),
        )
    }
}

@Composable
private fun LegalLink(text: String, onClick: () -> Unit) {
    Text(
        text,
        style = TextStyle(fontSize = 12.sp, color = PaywallColors.Green, textDecoration = TextDecoration.Underline),
        modifier = Modifier.clickable(role = Role.Button, onClick = onClick).padding(4.dp),
    )
}
