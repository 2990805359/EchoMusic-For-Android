package com.hoowhoami.echomusic.mobile

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ExploreCatalogTest {
    @Test fun albumsMergeRegionsByDateAndKeepDetailId() {
        val response = JSONObject("""{"data":{
            "chn":[{"albumname":"甲","albumid":1,"publishtime":"2026-01-01"}],
            "kor":[{"albumname":"乙","albumid":2,"publishtime":"2026-02-01"}]
        }}""")
        assertEquals(listOf("2", "1"), response.newAlbums("全部").map { it.id })
        assertEquals("乙", response.newAlbums("韩国").single().title)
        assertTrue(response.newAlbums("欧美").isEmpty())
    }

    @Test fun artistFiltersUseServiceCodesAndDeduplicateHotEntries() {
        assertEquals(3, artistQuery("女", "音乐人").getInt("musician"))
        assertEquals(2, artistQuery("女", "音乐人").getInt("sextypes"))
        assertEquals(8, artistQuery("组合", "闽南语").getInt("type"))
        val groups = JSONObject("""{"data":{"info":[
            {"title":"热门","singer":[{"singername":"Ann","singerid":7}]},
            {"title":"A","singer":[{"singername":"Ann","singerid":7}]},
            {"title":"B","singer":[]}
        ]}}""").artistGroups()
        assertEquals(listOf("热门", "A"), groups.keys.toList())
        assertEquals("7", groups.artists("全部").single().id)
        assertEquals("Ann", groups.artists("A").single().title)
    }
}
