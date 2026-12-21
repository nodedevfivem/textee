package com.nodedev.textee

enum class Tab(val label: String) { PERSONAL("Personal"), OTP("OTP"), BANKS("Banks"), PROMOS("Promos"), SPAM("Spam") }

/** Sorts texts into tabs using only rules on the phone. Pure Kotlin, so it can be unit tested. */
object Classify {
    private val codeWords = Regex("""\b(otp|one[- ]?time|verification|verify|passcode|pass code|security code|login code|access code|authentication|pin|code)\b""", RegexOption.IGNORE_CASE)
    private val codeShape = Regex("""(?<![\w.,/-])(?:[A-Z]{1,3}-)?(\d{4,8}|\d{3}[ -]\d{3})(?![\w/-]|[.,]\d)""")
    private val moneyBefore = Regex("""(?<![a-z])(php|₱|p|\$|usd)\s*$""", RegexOption.IGNORE_CASE)
    private val link = Regex("""(https?://\S+|\b(?:[a-z0-9-]+\.)+(?:com|net|org|info|top|xyz|cc|vip|shop|online|site|link|ph|ly|me|co|io|club|icu|cn|app|live|win|bet|asia)\b(?:/\S*)?)""", RegexOption.IGNORE_CASE)
    private val urgent = Regex("""\b(locked|suspend\w*|deactivat\w*|expir\w*|immediately|urgent|today|within \d+ ?(?:h|hours?)|last chance|final notice|unusual)\b""", RegexOption.IGNORE_CASE)
    private val bait = Regex("""\b(won|winner|prize|jackpot|casino|slots?|bonus|free ?bet|claim|reward|points|log ?in|confirm|update your|verify your|hiring|part[- ]?time|earn|loan|refund|parcel|delivery failed|redeem)\b""", RegexOption.IGNORE_CASE)
    private val bank = Regex("""\b(bank|gcash|maya|paymaya|bdo|bpi|metrobank|landbank|pnb|unionbank|rcbc|securitybank|chinabank|seabank|gotyme|tonik|cimb|eastwest|psbank|account ending|available balance|credited|debited|transaction|statement)\b""", RegexOption.IGNORE_CASE)
    private val promo = Regex("""\b(promo|sale|discount|% off|voucher|register|reg to|text stop|unlimited|unli\w*|valid until|gb|buy one|free shipping)\b""", RegexOption.IGNORE_CASE)
    private val alert = Regex("""(ndrrmc|pagasa|phivolcs|redcross|doh|dict|comelec|\b911\b)""", RegexOption.IGNORE_CASE)

    /** Real phone numbers are digits; companies use names such as "MyBank" or short codes. */
    fun isPerson(address: String): Boolean =
        address.none { it.isLetter() } && address.count { it.isDigit() } >= 9

    fun code(body: String): String? {
        if (!codeWords.containsMatchIn(body)) return null
        val hits = codeShape.findAll(body).filter { m -> !moneyBefore.containsMatchIn(body.substring(0, m.range.first)) }.toList()
        if (hits.isEmpty()) return null
        val words = codeWords.findAll(body).map { it.range.first }.toList()
        val best = hits.minByOrNull { h -> words.minOf { w -> kotlin.math.abs(w - h.range.first) } }!!
        return best.groupValues[1].filter { it.isDigit() }
    }

    fun hasLink(body: String) = link.containsMatchIn(body)
    fun links(body: String) = link.findAll(body).map { it.range to it.value.trimEnd('.', ',', ')', '!', '?') }.toList()

    /** Plain-language reasons why a text looks like a scam. Two or more means Spam. */
    fun scamReasons(address: String, body: String, inContacts: Boolean): List<String> {
        if (inContacts) return emptyList()
        val out = mutableListOf<String>()
        val l = hasLink(body)
        val person = isPerson(address)
        if (person && bank.containsMatchIn(body)) out += "It talks like a bank, but comes from an ordinary number"
        if (person && l) out += "An unknown number sent you a link"
        if (l && urgent.containsMatchIn(body)) out += "It rushes you to open a link"
        if (l && bait.containsMatchIn(body)) out += "The link goes with a prize, login or money offer"
        return if (out.size >= 2) out else emptyList()
    }

    fun tab(address: String, body: String, inContacts: Boolean): Tab = when {
        inContacts -> Tab.PERSONAL
        alert.containsMatchIn(address) -> Tab.PERSONAL
        scamReasons(address, body, false).isNotEmpty() -> Tab.SPAM
        code(body) != null -> Tab.OTP
        isPerson(address) -> Tab.PERSONAL
        bank.containsMatchIn(address) -> Tab.BANKS
        promo.containsMatchIn(body) -> Tab.PROMOS
        bank.containsMatchIn(body) -> Tab.BANKS
        else -> Tab.PROMOS
    }

    /** Same person whether written +63917..., 0917... or 917... */
    fun key(address: String): String {
        if (address.any { it.isLetter() }) return address.trim().lowercase()
        val d = address.filter { it.isDigit() }
        return if (d.length > 10) d.takeLast(10) else d
    }
}
