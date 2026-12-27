package com.kavir.assistant.commands

/** Picks the destination (and an optional pickup) out of a spoken ride request. Pure logic. */
object RideRequest {
    data class Ride(val destination: String, val origin: String, val service: String = "")

    private val rideWords = setOf("اسنپ", "اسنپی", "snapp", "snap")
    private val trailing = setOf("بگیر", "بگیرید", "کن", "کنید", "لطفا", "برام", "برامون", "دیگه", "please", "for", "me")
    private val services = mapOf("ماشینی" to "car", "ماشین" to "car", "خودرو" to "car", "موتوری" to "bike", "موتور" to "bike", "باکس" to "box")
    private val here = setOf("", "لوکیشن من", "لوکیشنم", "موقعیت من", "موقعیت فعلی", "اینجا", "همینجا", "همین جا", "جایی که هستم", "my location", "here")

    /** "منو ببر صفایه": could mean a ride, so it is confirmed first. */
    fun takeMe(t: String): String? {
        val m = Regex("^(?:من(?:و| رو| را)?) ببر(?:ید)? (?:به |تا )?(.+)$").find(t) ?: return null
        return clean(m.groupValues[1]).ifEmpty { null }
    }

    private val patterns = listOf(
        Regex("(?:^| )(?:برم|بریم|برسم) (?:به |تا )?(.+)$"),
        Regex("(?:^| )(?:مقصد|به مقصد) (.+)$"),
        Regex("(?:^| )(?:تا|به|برای) (?!من(?: |$))(.+)$"),
        Regex("(?:^| )to (?!get |book |order )(.+)$")
    )

    private fun clean(s: String): String {
        val words = s.split(" ").filter { it.isNotEmpty() }.toMutableList()
        while (words.isNotEmpty() && (words.last() in trailing || words.last() in rideWords)) words.removeAt(words.size - 1)
        return words.joinToString(" ")
    }

    fun mentionsRide(t: String): Boolean = t.split(" ").any { it in rideWords }

    /** "می خوام برم X" without naming Snapp. Always confirmed with the user before anything happens. */
    fun impliedDestination(t: String): String? {
        val m = Regex("^(?:من )?(?:می ?خوام|می ?خواهم) برم (?:به |تا )?(.+)$").find(t) ?: return null
        val dest = clean(m.groupValues[1])
        return if (dest.isEmpty() || dest.startsWith("بخواب") || dest.startsWith("بخوابم")) null else dest
    }

    /** [t] is normalised text that mentions a ride. An empty destination means it was not said. */
    fun parse(text: String): Ride {
        // "اسنپ ماشینی": the kind of ride is not part of an address.
        val words = text.split(" ")
        val at = words.indexOfFirst { it in services }
        val named = at > 0 && (words[at - 1] in rideWords || words[at].endsWith("ی"))
        val service = if (named) services.getValue(words[at]) else ""
        val t = if (named) words.filterIndexed { i, _ -> i != at }.joinToString(" ") else text
        val from = Regex("(?:^| )(?:از|from) (.+?) (?:تا|به|to) (.+)$").find(t)
        if (from != null) {
            val origin = clean(from.groupValues[1])
            return Ride(clean(from.groupValues[2]), if (origin in here) "" else origin, service)
        }
        for (p in patterns) {
            val m = p.find(t) ?: continue
            val dest = clean(m.groupValues[1])
            if (dest.isNotEmpty()) return Ride(dest, "", service)
        }
        return Ride("", "", service)
    }
}
