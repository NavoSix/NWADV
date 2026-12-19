package com.northwoodsadv.ride.osm

import com.northwoodsadv.ride.geo.GeoPoint

class OsmWay(val id: Long, val tags: Map<String, String>, val points: List<GeoPoint>) {
    operator fun get(k: String) = tags[k]
    val isClosed get() = points.size > 3 && points.first().lat == points.last().lat && points.first().lon == points.last().lon
}

/** An area: outer rings (closed) and holes. */
class OsmArea(val id: Long, val tags: Map<String, String>, val outers: List<List<GeoPoint>>, val inners: List<List<GeoPoint>>)

/** A tagged point: a viewpoint, a named boulder, a church, a historical marker... */
class OsmNode(val id: Long, val tags: Map<String, String>, val point: GeoPoint) {
    operator fun get(k: String) = tags[k]
}

class OsmData(
    val ways: List<OsmWay>,
    val areas: List<OsmArea>,
    val nodes: List<OsmNode> = emptyList(),
    /** Building footprints (closed ways). */
    val buildings: List<OsmWay> = emptyList(),
) {
    companion object {
        val EMPTY = OsmData(emptyList(), emptyList())
    }
}
