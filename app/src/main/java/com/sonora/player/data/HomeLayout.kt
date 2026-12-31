package com.sonora.player.data

/** The parts of Home you can move or hide, in the order they come in until you do. */
enum class HomeSection(val id: String, val title: String, val online: Boolean = false) {
    DJ("dj", "Ask the DJ"),
    NOW("now", "Right now"),
    PLACE("place", "Music for where you are"),
    PICKS("picks", "Top picks"),
    RECENT("recent", "Recently played"),
    ARTISTS("artists", "Your artists"),
    NEW_RELEASES("new", "New from your artists", online = true),
    CONCERTS("concerts", "Concerts near you"),
    ON_THIS_DAY("otd", "On this day"),
    TRIP("trip", "Fit my trip"),
    TOP_SONGS("songs", "Top songs", online = true),
    TOP_ALBUMS("albums", "Top albums", online = true),
    MIXES("mixes", "More mixes for you"),
    BECAUSE("because", "Because you listened to…"),
    RADIO("radio", "Live radio"),
    PODCASTS("podcasts", "Podcasts"),
    PLAYLISTS("playlists", "Your playlists"),
    TASTE("taste", "Playlists for your taste", online = true),
    FEED("feed", "YouTube Music's shelves", online = true),
    ADDED("added", "Recently added"),
}

/** Home's order as it's stored: section ids with commas between, "-" in front of a hidden one. */
data class HomeLayout(val order: List<HomeSection>, val hidden: Set<HomeSection>) {
    val shown get() = order.filterNot { it in hidden }

    fun store() = order.joinToString(",") { (if (it in hidden) "-" else "") + it.id }

    fun move(from: Int, to: Int) = copy(order = order.toMutableList().apply { add(to, removeAt(from)) })
    fun toggle(s: HomeSection) = copy(hidden = if (s in hidden) hidden - s else hidden + s)

    companion object {
        val DEFAULT = HomeLayout(HomeSection.entries, emptySet())

        /** Ids no longer known are dropped; a section newer than what's stored goes after the one it normally follows. */
        fun parse(text: String): HomeLayout {
            if (text.isBlank()) return DEFAULT
            val byId = HomeSection.entries.associateBy { it.id }
            val order = ArrayList<HomeSection>()
            val hidden = HashSet<HomeSection>()
            text.split(',').forEach { raw ->
                val s = byId[raw.trim().removePrefix("-")] ?: return@forEach
                if (s in order) return@forEach
                order += s
                if (raw.trim().startsWith("-")) hidden += s
            }
            HomeSection.entries.forEach { s ->
                if (s in order) return@forEach
                val before = HomeSection.entries.take(s.ordinal).lastOrNull { it in order }
                order.add(if (before == null) 0 else order.indexOf(before) + 1, s)
            }
            return HomeLayout(order, hidden)
        }
    }
}
