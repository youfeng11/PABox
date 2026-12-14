package com.youfeng.pabox.steam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WorkshopLinkTest {
    @Test fun preservesGameCategoriesAndItemIds() {
        for (tag in listOf("mod", "translation", "Prison", "Scenario", "Other%20Tag")) {
            val path = "steamcommunity.com/workshop/browse?appid=233450&requiredtags%5B%5D=$tag"
            assertEquals("https://$path", WorkshopLink.normalize("http://$path"))
        }
        for (path in listOf("workshop/browse?appid=233450", "sharedfiles/filedetails/?id=3456789012",
            "workshop/filedetails/?id=987654321&searchtext=abc%20def", "app/233450/workshop/")) {
            val url = "https://steamcommunity.com/$path"
            assertEquals(url, WorkshopLink.normalize(url))
        }
    }

    @Test fun rejectsOtherSitesCommandsAndMalformedTargets() {
        for (path in listOf("workshop/browse?appid=1", "workshop/browse?appid=233450&appid=42",
            "sharedfiles/filedetails/?id=abc", "sharedfiles/filedetails/?id=12\nsteam://exit",
            "workshop/browse?appid=233450&tag=%", "profile/123", "app/233450/workshop/../other")) {
            assertNull(WorkshopLink.normalize("https://steamcommunity.com/$path"))
        }
        assertNull(WorkshopLink.normalize("https://steamcommunity.com@example.org/workshop/browse?appid=233450"))
        assertNull(WorkshopLink.normalize("steam://exit"))
    }
}
