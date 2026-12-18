package com.gursoft.vidcat.model

import com.gursoft.vidcat.t
import kotlinx.serialization.Serializable

@Serializable
enum class Network { YouTube, Instagram, TikTok, Facebook, X, LinkedIn, Snapchat, Pinterest, WhatsApp, Telegram, Twitch, Vimeo, Threads, General }

/** Ready-made canvas sizes for every major social network. */
@Serializable
enum class FormatPreset(
    val platform: Network,
    private val tr: String,
    private val en: String,
    val width: Int,
    val height: Int,
) {
    YouTube(Network.YouTube, "Video", "Video", 1920, 1080),
    YouTubeShorts(Network.YouTube, "Shorts", "Shorts", 1080, 1920),
    InstagramReels(Network.Instagram, "Reels", "Reels", 1080, 1920),
    InstagramStory(Network.Instagram, "Hikâye", "Story", 1080, 1920),
    InstagramPost(Network.Instagram, "Gönderi kare", "Square post", 1080, 1080),
    InstagramPortrait(Network.Instagram, "Gönderi dikey", "Portrait post", 1080, 1350),
    InstagramLandscape(Network.Instagram, "Gönderi yatay", "Landscape post", 1080, 566),
    TikTok(Network.TikTok, "Video", "Video", 1080, 1920),
    FacebookFeed(Network.Facebook, "Akış", "Feed", 1080, 1080),
    FacebookPortrait(Network.Facebook, "Dikey", "Portrait", 1080, 1350),
    FacebookStory(Network.Facebook, "Hikâye / Reels", "Story / Reels", 1080, 1920),
    FacebookLandscape(Network.Facebook, "Yatay", "Landscape", 1920, 1080),
    XLandscape(Network.X, "Yatay", "Landscape", 1920, 1080),
    XSquare(Network.X, "Kare", "Square", 1080, 1080),
    XPortrait(Network.X, "Dikey", "Portrait", 1080, 1350),
    LinkedInLandscape(Network.LinkedIn, "Yatay", "Landscape", 1920, 1080),
    LinkedInSquare(Network.LinkedIn, "Kare", "Square", 1080, 1080),
    LinkedInVertical(Network.LinkedIn, "Dikey", "Vertical", 1080, 1920),
    Snapchat(Network.Snapchat, "Spotlight / Hikâye", "Spotlight / Story", 1080, 1920),
    PinterestPin(Network.Pinterest, "Pin 2:3", "Pin 2:3", 1000, 1500),
    PinterestIdea(Network.Pinterest, "Fikir pini", "Idea pin", 1080, 1920),
    WhatsAppStatus(Network.WhatsApp, "Durum", "Status", 1080, 1920),
    Telegram(Network.Telegram, "Video", "Video", 1920, 1080),
    TelegramStory(Network.Telegram, "Hikâye", "Story", 1080, 1920),
    Twitch(Network.Twitch, "Klip", "Clip", 1920, 1080),
    Vimeo(Network.Vimeo, "Video", "Video", 1920, 1080),
    Threads(Network.Threads, "Dikey", "Vertical", 1080, 1920),
    Widescreen(Network.General, "Geniş 16:9", "Widescreen 16:9", 1920, 1080),
    Vertical(Network.General, "Dikey 9:16", "Vertical 9:16", 1080, 1920),
    Square(Network.General, "Kare 1:1", "Square 1:1", 1080, 1080),
    Portrait45(Network.General, "Dikey 4:5", "Portrait 4:5", 1080, 1350),
    Classic(Network.General, "Klasik 4:3", "Classic 4:3", 1440, 1080),
    Cinema(Network.General, "Sinema 2.39:1", "Cinema 2.39:1", 2560, 1072),
    Custom(Network.General, "Özel", "Custom", 1920, 1080);

    val label: String get() = t(tr, en)
    val ratioLabel: String
        get() {
            fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)
            val g = gcd(width, height)
            val w = width / g
            val h = height / g
            return if (w > 50 || h > 50) {
                val r = width.toFloat() / height
                val rounded = (r * 100).toInt() / 100f
                "$rounded:1"
            } else "$w:$h"
        }
}

val Network.displayName: String
    get() = when (this) {
        Network.X -> "X (Twitter)"
        Network.General -> t("Genel", "General")
        else -> name
    }

@Serializable
enum class FilterPreset(private val tr: String, private val en: String) {
    None("Yok", "None"),
    Vivid("Canlı", "Vivid"),
    Cinematic("Sinematik", "Cinematic"),
    Warm("Sıcak", "Warm"),
    Cool("Soğuk", "Cool"),
    Vintage("Vintage", "Vintage"),
    Fade("Soluk", "Faded"),
    Mono("Siyah beyaz", "Mono"),
    Noir("Noir", "Noir"),
    Golden("Altın saat", "Golden hour"),
    TealOrange("Turuncu-mavi", "Teal & orange"),
    Pastel("Pastel", "Pastel"),
    Drama("Dram", "Drama"),
    Sepia("Sepya", "Sepia"),
    Bright("Aydınlık", "Bright"),
    Moody("Kasvetli", "Moody"),
    Night("Gece", "Night");

    val label get() = t(tr, en)
    /** The first four are free; the rest need Pro. */
    val isPro get() = ordinal > Cool.ordinal
}

@Serializable
enum class TransitionType(private val tr: String, private val en: String) {
    None("Düz kesme", "Cut"),
    Fade("Çapraz erime", "Cross dissolve"),
    DipBlack("Siyaha", "Dip to black"),
    DipWhite("Beyaza", "Dip to white"),
    SlideLeft("İt sola", "Push left"),
    SlideRight("İt sağa", "Push right"),
    SlideUp("İt yukarı", "Push up"),
    Wipe("Silme", "Wipe"),
    ZoomIn("Yakınlaş", "Zoom in"),
    ZoomOut("Uzaklaş", "Zoom out"),
    Spin("Döndür", "Spin"),
    Circle("İris", "Iris"),
    Flash("Flaş", "Flash"),
    SlideDown("İt aşağı", "Push down"),
    WipeLeft("Silme sola", "Wipe left"),
    WipeUp("Silme yukarı", "Wipe up"),
    WipeDown("Silme aşağı", "Wipe down"),
    Diamond("Elmas", "Diamond"),
    Clock("Saat", "Clock"),
    Blinds("Jaluzi", "Blinds"),
    DoorOpen("Kapı aç", "Doors open"),
    DoorClose("Kapı kapa", "Doors close"),
    Bars("Şeritler", "Stripes"),
    Squares("Kareler", "Squares"),
    Heart("Kalp", "Heart"),
    Swirl("Girdap", "Swirl"),
    Bounce("Zıpla", "Bounce"),
    Glitch("Bozulma", "Glitch"),
    Shake("Sallan", "Shake"),
    ZoomSpin("Dönen zoom", "Zoom spin"),
    Pull("Üstüne kaydır", "Slide over"),
    Burn("Yanık", "Burn"),
    FilmDissolve("Film erime", "Film dissolve"),
    DipColor("Renge geçiş", "Dip to color"),
    LumaFade("Işıkla erime", "Luma fade"),
    IrisSquare("Kare iris", "Square iris"),
    DoorsVertical("Kapı dikey", "Doors vertical"),
    PagePeel("Sayfa çevir", "Page peel"),
    WhipPan("Hızlı savur", "Whip pan"),
    BlurFade("Bulanık geçiş", "Blur"),
    LightLeak("Işık sızması", "Light leak"),
    Flip("Kart çevir", "Flip"),
    Cube("Küp", "3D cube");

    val label get() = t(tr, en)
    /** The first five are free; the rest need Pro. */
    val isPro get() = ordinal > SlideRight.ordinal
}

@Serializable
enum class AnimType(private val tr: String, private val en: String) {
    None("Yok", "None"),
    Fade("Belir", "Fade"),
    Pop("Zıpla", "Pop"),
    SlideUp("Aşağıdan", "From below"),
    SlideLeft("Sağdan", "From right"),
    Zoom("Büyü", "Zoom"),
    Typewriter("Daktilo", "Typewriter"),
    SlideDown("Yukarıdan", "From above"),
    SlideRight("Soldan", "From left"),
    Spin("Dönerek", "Spin"),
    Shrink("Küçülerek", "Shrink"),
    Bounce("Sekerek", "Bounce"),
    Wiggle("Sallanarak", "Wiggle");

    val label get() = t(tr, en)
    /** The original six are free; the newer ones need Pro. */
    val isPro get() = ordinal > Typewriter.ordinal
}

@Serializable
enum class VoiceEffect(private val tr: String, private val en: String) {
    None("Yok", "None"),
    Chipmunk("Sincap", "Chipmunk"),
    Deep("Kalın", "Deep"),
    Robot("Robot", "Robot"),
    Telephone("Telefon", "Telephone"),
    Radio("Radyo", "Radio"),
    Echo("Yankı", "Echo"),
    Hall("Salon", "Hall");

    val label get() = t(tr, en)
    /** Only Pro members can pick it. */
    val isPro get() = this in setOf(Robot, Radio, Echo, Hall)
}

@Serializable
enum class FontChoice(private val tr: String, private val en: String) {
    Sans("Sade", "Sans"),
    Serif("Klasik", "Serif"),
    Mono("Daktilo", "Mono"),
    Script("El yazısı", "Script");

    val label get() = t(tr, en)
}

@Serializable
enum class StickerKind(val animated: Boolean = false) {
    Emoji,
    Location,
    Date,
    Time,
    Heart(true),
    Sparkle(true),
    Confetti(true),
    Rec(true),
    Subscribe(true),
    Like(true),
    Arrow(true);

    val label: String
        get() = when (this) {
            Emoji -> "Emoji"
            Location -> t("Konum", "Location")
            Date -> t("Tarih", "Date")
            Time -> t("Saat", "Time")
            Heart -> t("Kalp", "Heart")
            Sparkle -> t("Pırıltı", "Sparkle")
            Confetti -> t("Konfeti", "Confetti")
            Rec -> "REC"
            Subscribe -> t("Abone ol", "Subscribe")
            Like -> t("Beğen", "Like")
            Arrow -> t("Ok", "Arrow")
        }
}

@Serializable
enum class TickerTemplate(private val tr: String, private val en: String, val defaultY: Float) {
    Breaking("Son dakika bandı", "Breaking news band", 0.86f),
    Scrolling("Kayan yazı", "Scrolling ticker", 0.95f),
    LowerThird("İsim alt yazısı", "Lower third", 0.80f),
    Live("Canlı yayın etiketi", "Live bug", 0.08f),
    Score("Skor tabelası", "Scoreboard", 0.08f),
    Headline("Manşet", "Headline", 0.5f);

    val label get() = t(tr, en)

    val defaultText: String
        get() = when (this) {
            Breaking -> t("Haber başlığını buraya yazın", "Type the headline here")
            Scrolling -> t("Gündemdeki gelişmeler burada kayarak geçer  •  Yeni haberleri ekleyin", "Latest updates scroll by here  •  Add your stories")
            LowerThird -> t("Ad Soyad", "Full Name")
            Live -> t("İstanbul", "Istanbul")
            Score -> t("EV 2 - 1 DEP", "HOME 2 - 1 AWAY")
            Headline -> t("Büyük manşet", "Big headline")
        }

    val defaultSub: String
        get() = when (this) {
            Breaking -> t("SON DAKİKA", "BREAKING")
            Scrolling -> t("GÜNDEM", "NEWS")
            LowerThird -> t("Unvan veya açıklama", "Title or role")
            Live -> t("CANLI", "LIVE")
            Score -> "72'"
            Headline -> t("ÖZEL HABER", "EXCLUSIVE")
        }
}

val AccentColors = listOf(0xFFE53935, 0xFF1E88E5, 0xFFFB8C00, 0xFF43A047, 0xFF8E24AA, 0xFF212121, 0xFFFDD835)

val TextColors = listOf(0xFFFFFFFF, 0xFF000000, 0xFFFDD835, 0xFFFF5252, 0xFF40C4FF, 0xFF69F0AE, 0xFFE040FB, 0xFFFF9100)

val EmojiSets: List<Pair<String, List<String>>> = listOf(
    "😀" to "😀 😃 😄 😁 😆 😅 😂 🤣 🥲 😊 😇 🙂 😉 😍 🥰 😘 😎 🤩 🥳 😏 😮 😱 😭 😡 🤯 🥶 🤔 🤫 🙄 😴 🤤 😷".split(" "),
    "❤️" to "❤️ 🧡 💛 💚 💙 💜 🖤 🤍 💔 💕 💖 💯 🔥 ✨ ⭐ 🌟 💥 💫 ⚡ 🎉 🎊 🎈 🎁 🏆 🥇 👑 💎 💰".split(" "),
    "👍" to "👍 👎 👏 🙌 🙏 💪 👋 🤝 ✌️ 🤞 👌 🤙 👉 👈 👆 👇 ☝️ ✋ 🫶 👀 🧠 🗣️".split(" "),
    "🌍" to "🌍 🌙 ☀️ 🌈 ☁️ ❄️ 🌊 🌸 🌹 🌻 🌴 🍀 🍁 🐶 🐱 🦁 🐼 🦄 🐝 🦋 🐬".split(" "),
    "🍕" to "🍕 🍔 🍟 🌮 🍣 🍜 🍰 🍩 🍫 🍿 ☕ 🍵 🧋 🍹 🍷 🍺 🥂 🍎 🍓 🍉 🥑".split(" "),
    "⚽" to "⚽ 🏀 🏈 ⚾ 🎾 🏐 🏓 🥊 🎮 🎯 🎲 🎸 🎧 🎤 🎬 📸 🎥 ✈️ 🚗 🏍️ 🚀 🏖️ 🏔️ 🗽 🕌".split(" "),
    "✅" to "✅ ❌ ❗ ❓ ⚠️ 🔔 📌 📍 🆕 🆒 🔝 ▶️ ⏸️ ⏩ 🔴 🟢 🔵 ⬆️ ⬇️ ➡️ ⬅️ 💬 💭".split(" "),
)
