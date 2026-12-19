package com.northwoodsadv.ride.render

import com.northwoodsadv.ride.terrain.FlatElevation
import com.northwoodsadv.ride.world.Ground
import kotlin.test.Test
import kotlin.test.assertTrue

/** A long, slow ford fills the wake with rings: its mesh must hold them all (it used to overflow and crash). */
class WakeFxTest {
    @Test fun meshHoldsTheMostRingsAndDrops() {
        val fx = WakeFx(Ground(FlatElevation(100.0), emptyList()))
        fx.fillToLimit()
        val mb = fx.build(0.0, 0.0, 0.0)
        assertTrue(mb.vertCount <= WakeFx.MAX_VERTS, "${mb.vertCount} vertices of ${WakeFx.MAX_VERTS}")
        assertTrue(mb.idxCount <= WakeFx.MAX_INDICES, "${mb.idxCount} indices of ${WakeFx.MAX_INDICES}")
        assertTrue(WakeFx.MAX_VERTS < Short.MAX_VALUE, "indices are shorts")
    }
}
