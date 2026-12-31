package com.sonora.player.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeLayoutTest {
    @Test
    fun comesBackAsStored() {
        val l = HomeLayout.DEFAULT.move(3, 0).toggle(HomeSection.TRIP)
        assertEquals(l, HomeLayout.parse(l.store()))
        assertFalse(HomeSection.TRIP in l.shown)
    }

    @Test
    fun aNewSectionGoesWhereItNormallyIs() {
        val l = HomeLayout.parse("recent,-picks,gone,artists,recent")
        assertEquals(HomeSection.entries.size, l.order.size)
        assertEquals(l.order.indexOf(HomeSection.ARTISTS) + 1, l.order.indexOf(HomeSection.NEW_RELEASES))
        assertTrue(HomeSection.PICKS in l.hidden)
    }
}
