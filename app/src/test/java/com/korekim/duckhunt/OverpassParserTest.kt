package com.korekim.duckhunt

import com.korekim.duckhunt.data.OverpassParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OverpassParserTest {

    @Test
    fun parseResponse_handlesNodesWaysAndFallbacks() {
        val json = """
            {
              "elements": [
                {
                  "type": "node",
                  "id": 1001,
                  "lat": 40.7128,
                  "lon": -74.0060,
                  "tags": {
                    "man_made": "surveillance",
                    "surveillance:type": "ALPR",
                    "manufacturer": "Flock Safety",
                    "note": "pipe|value~tilde\nnewline"
                  }
                },
                {
                  "type": "way",
                  "id": 1001,
                  "center": { "lat": 40.7130, "lon": -74.0065 },
                  "tags": {
                    "man_made": "surveillance",
                    "surveillance": "public",
                    "manufacturer": null,
                    "surveillance:type": ""
                  }
                },
                {
                  "type": "node",
                  "id": 9999
                }
              ]
            }
        """.trimIndent()

        val nodes = OverpassParser.parseResponse(json)
        assertNotNull(nodes)
        assertEquals(2, nodes!!.size)

        val first = nodes[0]
        assertEquals("node:1001", first.uid)
        assertEquals("Flock Safety ALPR", first.displayLabel)
        assertEquals("pipe|value~tilde\nnewline", first.tagsMap["note"])

        val second = nodes[1]
        assertEquals("way:1001", second.uid)
        assertEquals("unknown manufacturer public", second.displayLabel)
        assertEquals(40.7130, second.lat, 1e-6)
        assertEquals(-74.0065, second.lon, 1e-6)
    }

    @Test
    fun parseResponse_returnsNullOnHtmlErrorPage() {
        val html = "<html><body><h1>429 Too Many Requests</h1></body></html>"
        assertNull(OverpassParser.parseResponse(html))
    }

    @Test
    fun parseResponse_emptyElementsReturnsEmptyList() {
        val nodes = OverpassParser.parseResponse("""{"elements": []}""")
        assertNotNull(nodes)
        assertTrue(nodes!!.isEmpty())
    }

    @Test
    fun findNearest_selectsClosestNode() {
        val nodes = OverpassParser.parseResponse(
            """
            {
              "elements": [
                { "type": "node", "id": 1, "lat": 40.7200, "lon": -74.0060 },
                { "type": "node", "id": 2, "lat": 40.7129, "lon": -74.0060 }
              ]
            }
            """.trimIndent()
        )!!
        val nearest = OverpassParser.findNearest(40.7128, -74.0060, nodes)
        assertNotNull(nearest)
        assertEquals(2L, nearest!!.first.id)
    }
}
