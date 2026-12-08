package com.spendchecker.core.parsing

/**
 * Splits squashed merchant ids into words so the category model can read them:
 * "govindmedicalstores" -> "govind medical stores", "fantompubbrewerykitc" -> "fantom pub brewery kitc".
 *
 * Uses a small general vocabulary of shop and business words (not shop names). Letters that aren't part of
 * a known word stay together as one chunk ("govind"). A token is only split when known words cover most of
 * it, so brand names like "bachoomalsons" are left alone.
 */
object WordSplitter {
    private const val MIN_TOKEN = 10
    private const val MIN_KNOWN_SHARE = 0.5

    fun split(token: String): String {
        val t = token.lowercase()
        if (t.length < MIN_TOKEN || !t.all { it in 'a'..'z' }) return token
        val n = t.length
        // best[i] = (unknown letters, pieces) for t[0 until i]; fewer unknown letters first, then fewer pieces.
        val unknown = IntArray(n + 1) { Int.MAX_VALUE / 2 }
        val pieces = IntArray(n + 1) { Int.MAX_VALUE / 2 }
        val back = IntArray(n + 1) { -1 }
        val known = BooleanArray(n + 1)
        unknown[0] = 0; pieces[0] = 0
        for (i in 1..n) {
            // one unknown letter
            consider(i, i - 1, unknown[i - 1] + 1, pieces[i - 1] + 1, false, unknown, pieces, back, known)
            for (len in MIN_WORD..minOf(MAX_WORD, i)) {
                val j = i - len
                if (t.substring(j, i) in VOCAB) consider(i, j, unknown[j], pieces[j] + 1, true, unknown, pieces, back, known)
            }
        }
        if (n - unknown[n] < n * MIN_KNOWN_SHARE) return token
        // Walk back, gluing runs of unknown letters into one chunk. Each piece: text to "is a known word".
        val out = ArrayDeque<Pair<String, Boolean>>()
        var i = n
        var pendingUnknown = StringBuilder()
        while (i > 0) {
            val j = back[i]
            if (known[i]) {
                if (pendingUnknown.isNotEmpty()) { out.addFirst(pendingUnknown.reverse().toString() to false); pendingUnknown = StringBuilder() }
                out.addFirst(t.substring(j, i) to true)
            } else {
                pendingUnknown.append(t[j])
            }
            i = j
        }
        if (pendingUnknown.isNotEmpty()) out.addFirst(pendingUnknown.reverse().toString() to false)
        // One known word plus a short leftover is a real word we don't list: "hospitality" = hospital + ity,
        // "restaurants" = restaurant + s. Keep it whole. ("sunnybakery" = sunny + bakery still splits.)
        if (out.count { it.second } == 1 && out.any { !it.second && it.first.length < MIN_LEFTOVER }) return token
        return out.joinToString(" ") { it.first }
    }

    private fun consider(
        i: Int, j: Int, u: Int, p: Int, isWord: Boolean,
        unknown: IntArray, pieces: IntArray, back: IntArray, known: BooleanArray,
    ) {
        if (u < unknown[i] || (u == unknown[i] && p < pieces[i])) {
            unknown[i] = u; pieces[i] = p; back[i] = j; known[i] = isWord
        }
    }

    private const val MIN_WORD = 3
    private const val MIN_LEFTOVER = 4
    private const val MAX_WORD = 13

    /** General shop/business words. Add words, never specific shop names. */
    private val VOCAB: Set<String> = """
        store stores shop shoppe mart market supermarket super bazar bazaar retail trading traders trade
        enterprise enterprises agency agencies sons brothers company corporation corp limited private industries
        international global india indian national state civil supplies services service solutions systems
        medical medicals medicine medicines pharma pharmacy chemist chemists drug drugs clinic hospital health care
        diagnostic diagnostics lab labs dental optical opticals
        food foods kitchen kitchens cafe coffee tea chai bakery bakers bake cake cakes sweet sweets savour savoury snacks
        restaurant restaurants hospitality restro dhaba bhavan hotel hotels inn resort residency lodge stay pub bar brewery brewing beer bier
        wine wines liquor spirits beverages juice dairy milk ice cream pizza burger biryani grill diner eatery eats
        dining canteen mess tiffin juices fresh fruit fruits vegetables veg grocery grocers provision provisions general
        fashion fashions garments textiles textile clothing cloth clothes apparel wear footwear shoes boutique collection
        collections jewellers jewellery jewels watch watches gift gifts toys books book stationery electronics electricals
        mobile mobiles digital computer computers accessories furniture furnishing home decor hardware paints
        petrol pump fuel fuels filling station auto autos automobile automobiles motors motor tyre tyres car cars bike
        bikes travel travels tours tour holiday holidays parking toll transport logistics courier express delivery
        salon beauty parlour spa fitness gym yoga studio
        school academy classes tuition education institute college
        city new old high gate gates up down hill park garden central north south east west road nagar
        forest green blue red golden silver royal grand prime best first last one
        online pay payments bill bills recharge
        and the
    """.trim().split(Regex("""\s+""")).toSet()
}
