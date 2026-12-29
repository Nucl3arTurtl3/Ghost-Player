package org.imdtv.iptvtv.ui.live

import org.imdtv.iptvtv.data.db.CategoryEntity
import org.imdtv.iptvtv.data.model.Kind
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeSportCategoriesTest {
    private val cats = listOf("UK Sports", "Events", "News").map { CategoryEntity(providerId = 1, kind = Kind.LIVE, remoteId = it, name = it) }
    private fun pick(vararg names: String) = homeSportCategories(cats, names.toSet()).map { it.name }

    @Test fun byNameUntilPicked() {
        assertEquals(listOf("UK Sports"), pick())
        assertEquals(listOf("Events"), pick("Events"))
        assertEquals(listOf("UK Sports"), pick("Another playlist's"))
    }
}
