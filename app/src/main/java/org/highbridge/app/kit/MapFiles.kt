// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.app.kit

import org.json.JSONArray
import org.json.JSONObject
import org.w3c.dom.Element
import org.w3c.dom.Node
import javax.xml.parsers.DocumentBuilderFactory

/** Places in and out of KML, GeoJSON and GPX files, for Google Earth, CalTopo, Gaia, QGIS and the like. */
object MapFiles {
    /** The sender recorded for pins that came from a file. */
    const val FROM_FILE = "my-places"
    data class Place(val name: String, val about: String, val lat: Double, val lon: Double)
    /** The [places] in a file, and how many [shapes] (lines and areas) were left out. */
    data class Read(val places: List<Place>, val shapes: Int)
    const val MAX_BYTES = 5_000_000
    private const val MAX_PLACES = 500
    private const val NOT_A_MAP = "That isn't a KML, GeoJSON or GPX file."

    private fun x(s: String) = buildString { for (c in s) when (c) { '&' -> append("&amp;"); '<' -> append("&lt;"); '>' -> append("&gt;"); '"' -> append("&quot;"); else -> if (c >= ' ' || c == '\n' || c == '\t') append(c) } }
    fun kml(title: String, places: List<Place>): String = """<?xml version="1.0" encoding="UTF-8"?>""" + "\n<kml xmlns=\"http://www.opengis.net/kml/2.2\"><Document><name>${x(title)}</name>\n" +
        places.joinToString("") { "<Placemark><name>${x(it.name)}</name><description>${x(it.about)}</description><Point><coordinates>${it.lon},${it.lat}</coordinates></Point></Placemark>\n" } + "</Document></kml>\n"
    fun geoJson(places: List<Place>): String = JSONObject().put("type", "FeatureCollection").put("features", JSONArray(places.map {
        JSONObject().put("type", "Feature").put("properties", JSONObject().put("name", it.name).put("description", it.about))
            .put("geometry", JSONObject().put("type", "Point").put("coordinates", JSONArray(listOf(it.lon, it.lat)))) })).toString(1)

    private fun ok(la: Double, lo: Double) = la in -90.0..90.0 && lo in -180.0..180.0
    fun read(text: String): Read {
        require(text.length <= MAX_BYTES) { "That file is too big." }
        val t = text.trimStart('\uFEFF', ' ', '\n', '\r', '\t')
        val r = if (t.startsWith("{")) readGeoJson(runCatching { JSONObject(t) }.getOrElse { throw IllegalArgumentException(NOT_A_MAP) }) else readXml(t)
        return r.copy(places = r.places.take(MAX_PLACES))
    }

    private fun readGeoJson(root: JSONObject): Read {
        val out = mutableListOf<Place>(); var shapes = 0
        fun geometry(g: JSONObject, name: String, about: String) {
            fun point(c: JSONArray) { val lo = c.getDouble(0); val la = c.getDouble(1); if (ok(la, lo)) out += Place(name, about, la, lo) }
            when (g.optString("type")) {
                "Point" -> point(g.getJSONArray("coordinates"))
                "MultiPoint" -> g.getJSONArray("coordinates").let { a -> for (i in 0 until a.length()) point(a.getJSONArray(i)) }
                "GeometryCollection" -> g.getJSONArray("geometries").let { a -> for (i in 0 until a.length()) geometry(a.getJSONObject(i), name, about) }
                else -> shapes++
            }
        }
        fun feature(f: JSONObject) { val p = f.optJSONObject("properties"); f.optJSONObject("geometry")?.let { geometry(it, (p?.optString("name")?.ifBlank { null } ?: p?.optString("title")).orEmpty(), p?.optString("description").orEmpty()) } }
        when (root.optString("type")) {
            "FeatureCollection" -> root.getJSONArray("features").let { a -> for (i in 0 until a.length()) feature(a.getJSONObject(i)) }
            "Feature" -> feature(root)
            "Point", "MultiPoint", "LineString", "MultiLineString", "Polygon", "MultiPolygon", "GeometryCollection" -> geometry(root, "", "")
            else -> throw IllegalArgumentException(NOT_A_MAP)
        }
        return Read(out, shapes)
    }

    private fun readXml(t: String): Read {
        // Files come from anywhere: a document type could pull in other files or web addresses, and maps never need one.
        require(!t.contains("<!DOCTYPE", ignoreCase = true) && !t.contains("<!ENTITY", ignoreCase = true)) { "That file can't be opened safely." }
        val f = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true; isExpandEntityReferences = false }
        val root = runCatching { f.newDocumentBuilder().parse(t.toByteArray().inputStream()) }.getOrElse { throw IllegalArgumentException(NOT_A_MAP) }.documentElement
        fun name(n: Node) = n.localName ?: n.nodeName.substringAfter(':')
        fun all(e: Element, tag: String): List<Element> = buildList { val l = e.getElementsByTagNameNS("*", tag); for (i in 0 until l.length) add(l.item(i) as Element) }
        fun child(e: Element, tag: String): String { var n = e.firstChild; while (n != null) { if (name(n) == tag) return n.textContent.trim(); n = n.nextSibling }; return "" }
        return when (name(root)) {
            "kml" -> { var shapes = 0
                Read(all(root, "Placemark").flatMap { p ->
                    shapes += all(p, "LineString").size + all(p, "Polygon").size
                    all(p, "Point").mapNotNull { pt -> val c = child(pt, "coordinates").split(',').mapNotNull { it.trim().toDoubleOrNull() }
                        if (c.size >= 2 && ok(c[1], c[0])) Place(child(p, "name"), child(p, "description").replace(Regex("<[^>]*>"), " ").trim(), c[1], c[0]) else null }
                }, shapes) }
            "gpx" -> Read(all(root, "wpt").mapNotNull { w -> val la = w.getAttribute("lat").toDoubleOrNull(); val lo = w.getAttribute("lon").toDoubleOrNull()
                if (la != null && lo != null && ok(la, lo)) Place(child(w, "name"), child(w, "desc"), la, lo) else null }, all(root, "trk").size + all(root, "rte").size)
            else -> throw IllegalArgumentException(NOT_A_MAP)
        }
    }
}
