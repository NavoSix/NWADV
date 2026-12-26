package com.northwoodsadv.ride.screens

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.Input
import com.badlogic.gdx.ScreenAdapter
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.PerspectiveCamera
import com.badlogic.gdx.math.Matrix4
import com.badlogic.gdx.utils.Align
import com.northwoodsadv.ride.NwadvGame
import com.northwoodsadv.ride.hud.Dashboard
import com.northwoodsadv.ride.hud.GpsUnit
import com.northwoodsadv.ride.hud.RideControls
import com.northwoodsadv.ride.physics.Autopilot
import com.northwoodsadv.ride.physics.Motorcycle
import com.northwoodsadv.ride.render.BikeRenderer
import com.northwoodsadv.ride.render.CameraMode
import com.northwoodsadv.ride.render.ChaseCamera
import com.northwoodsadv.ride.render.ChunkBuilder
import com.northwoodsadv.ride.render.ChunkManager
import com.northwoodsadv.ride.render.Palette
import com.northwoodsadv.ride.render.WakeFx
import com.northwoodsadv.ride.render.WorldShader
import com.northwoodsadv.ride.route.RouteTracker
import com.northwoodsadv.ride.ui.Ui
import com.northwoodsadv.ride.world.Canopy
import com.northwoodsadv.ride.world.Landmark
import com.northwoodsadv.ride.world.Noise
import com.northwoodsadv.ride.world.World
import kotlin.math.abs
import kotlin.math.floor

class RideScreen(private val game: NwadvGame, private val world: World) : ScreenAdapter() {
    private val settings = game.settings
    private val model = com.northwoodsadv.ride.bikes.Bikes.byId(settings.bikeId)
    private val spec = model.spec
    private val bike = Motorcycle(spec, world.ground)
    private val tracker = RouteTracker(world.route).apply { nameTurns(world.ground.scenery.junctions) }
    private val autopilot = Autopilot(world.route, world.ground)
    private var autoRide = game.autoplay
    private val controls = RideControls(settings, game.platform.isTouchDevice)
    private val shader = WorldShader.create()
    private val baseH = world.ground.height(world.spawnX, world.spawnY, false)
    private val chunks = ChunkManager(ChunkBuilder(world.ground, baseH, settings.season), if (Gdx.app.type == com.badlogic.gdx.Application.ApplicationType.Desktop) 3 else 2)
    private val bikeRenderer = BikeRenderer(spec, model.look(com.northwoodsadv.ride.render.Detail.RIDE, settings.activePaint(model)))
    // In the helmet view the moving map is shown on the bike's own phone / GPS screen.
    private val navTex: com.badlogic.gdx.graphics.glutils.FrameBuffer? = bikeRenderer.navScreen?.let { ns ->
        val long = 512f
        val (fw, fh) = if (ns.width >= ns.height) long to long * ns.height / ns.width else long * ns.width / ns.height to long
        com.badlogic.gdx.graphics.glutils.FrameBuffer(com.badlogic.gdx.graphics.Pixmap.Format.RGBA8888, fw.toInt(), fh.toInt(), false).apply {
            colorBufferTexture.setFilter(com.badlogic.gdx.graphics.Texture.TextureFilter.Linear, com.badlogic.gdx.graphics.Texture.TextureFilter.Linear)
        }
    }
    private val navRegion = navTex?.let { com.badlogic.gdx.graphics.g2d.TextureRegion(it.colorBufferTexture).apply { flip(false, true) } }
    private val navBatch = com.badlogic.gdx.graphics.g2d.SpriteBatch(8)
    private val navM = Matrix4()
    private val gpsOnBike get() = navTex != null && chase.mode == CameraMode.HELMET
    private val cam = PerspectiveCamera(62f, Gdx.graphics.width.toFloat(), Gdx.graphics.height.toFloat())
    private val chase = ChaseCamera(cam).apply { mode = settings.camera; eyeSeated.set(bikeRenderer.eyeSeated); eyeStanding.set(bikeRenderer.eyeStanding)
        lookDownSeated = bikeRenderer.lookDownSeated; lookDownStanding = bikeRenderer.lookDownStanding }
    private val gps = GpsUnit(world, tracker, settings)
    private val dash = Dashboard(settings)

    // --- Adventure mode: fuel ---------------------------------------------------------------
    private val adventure = settings.adventure
    /** The tank (Adventure mode only). */
    private val fuel: com.northwoodsadv.ride.physics.Fuel? = if (adventure) com.northwoodsadv.ride.physics.Fuel(spec) else null
    private val fuelGauge = com.northwoodsadv.ride.hud.FuelGauge(settings)
    /** Gas stations and where each is along the route. */
    private val stations = world.ground.scenery.fuelStops.map { f ->
        val o = DoubleArray(2); world.route.project(f.x, f.y, 0.0, Double.MAX_VALUE, o); f to o[0]
    }
    private var fuelLastX = 0.0; private var fuelLastY = 0.0
    /** Filling up: the station, litres put in so far. */
    private var filling: com.northwoodsadv.ride.world.FuelStop? = null
    private var filled = 0.0
    private val bikeM = Matrix4()
    private val audio = com.northwoodsadv.ride.audio.RideAudio().apply { engine = model.sound }
    private var originE = 0.0; private var originN = 0.0

    private var paused = false
    /** Development: hide the HUD for clean screenshots (desktop --no-hud). */
    private val noHud = System.getProperty("nwadv.noHud") != null
    private var crashTimer = 0.0
    private var safeTimer = 0.0
    private var safeX = world.spawnX; private var safeY = world.spawnY; private var safeHeading = world.spawnHeading
    /** The landmark being passed, shown for a few seconds, and the ones already announced. */
    private var landmark: Landmark? = null
    private var landmarkTimer = 0.0
    private val announced = HashSet<Landmark>()
    private val achievements = com.northwoodsadv.ride.progress.AchievementTracker(settings, model.id) // only this bike's achievements
    /** A notice at the top of the screen: achievements unlocked, hero sections cleared or failed. */
    private class Card(val title: String, val body: String, val color: Color)
    /** Cards waiting their turn, shown one at a time. */
    private val unlockedQueue = ArrayDeque<Card>()
    private val heroes = com.northwoodsadv.ride.progress.HeroTracker(settings)
    private var unlockTimer = 0.0
    /** Started from a saved spot rather than the start of the route. */
    private var resumed = false
    private var banner: String? = null
    private var bannerTimer = 0.0
    private var notesTimer = if (world.notes.isEmpty()) 0.0 else 9.0
    private var wasCrashed = false
    /** Time of day, from the setting (or the real clock), running at the chosen speed. */
    private val day = com.northwoodsadv.ride.render.DayCycle(
        System.getProperty("nwadv.hour")?.toDoubleOrNull() // development: --hour
            ?: if (settings.startHour < 0) java.time.LocalTime.now().let { it.hour + it.minute / 60.0 } else settings.startHour,
        settings.timeSpeed, com.northwoodsadv.ride.render.DayCycle.dayOfYear(settings.season))
    private val headlight = bikeRenderer.look.headlight
    private val headPos = com.badlogic.gdx.math.Vector3()
    private val headDir = com.badlogic.gdx.math.Vector3()
    private val canopy = Palette.rgb(Palette.CANOPY)
    private val skyShader = WorldShader.createSky()
    private val skyQuad = com.badlogic.gdx.graphics.Mesh(true, 4, 6, com.badlogic.gdx.graphics.VertexAttribute.Position()).apply {
        setVertices(floatArrayOf(-1f, -1f, 0f, 1f, -1f, 0f, 1f, 1f, 0f, -1f, 1f, 0f))
        setIndices(shortArrayOf(0, 1, 2, 0, 2, 3))
    }
    private val wake = WakeFx(world.ground)
    private val fallsFx = com.northwoodsadv.ride.render.FallsFx(world.ground)
    /** 0..1: how much the air has cleared for a view (overlooks, summits, Enjoy the view). */
    private var vista = 0f
    private val vistaSpots = world.ground.scenery.landmarks.filter { it.kind == "Scenic view" || it.kind == "Summit" }

    private fun nearVista() = vistaSpots.any { kotlin.math.hypot(it.x - bike.x, it.y - bike.y) < 700 }
    private val lightSample = com.northwoodsadv.ride.world.GroundSample()
    private var bikeLight = 1f
    private var time = 0f
    /** Riding as a group: the club's computer riders, and a renderer for each of their bikes. */
    private var group: com.northwoodsadv.ride.group.GroupRide? = null
    private val groupLooks = ArrayList<BikeRenderer>()
    private val groupVoices = ArrayList<com.northwoodsadv.ride.audio.RideAudio.Voice>()
    /** Everyone off their bikes, standing (the player first, then the group's riders). */
    private val figures = arrayListOf(com.northwoodsadv.ride.render.RiderFigure(HELMETS[0]))

    init {
        bike.reset(world.spawnX, world.spawnY, world.spawnHeading)
        // Development: start part-way along the route (desktop --start-at <metres>).
        System.getProperty("nwadv.startAt")?.toDoubleOrNull()?.let { at ->
            val p = DoubleArray(3); world.route.pointAt(at, p); bike.reset(p[0], p[1], p[2])
        }
        // ... or at the pumps of a gas station ("fuel" or "fuel:<n>"), and with so much in the tank.
        System.getProperty("nwadv.startAt")?.takeIf { it.startsWith("fuel") }?.let { a ->
            val parts = a.split(":")
            val st = stations.getOrNull(parts.getOrNull(1)?.toIntOrNull() ?: 0)
            val back = parts.getOrNull(2)?.toDoubleOrNull()
            if (st != null && back == null) bike.reset(st.first.x, st.first.y, st.first.heading)
            else if (st != null) { val p = DoubleArray(3); world.route.pointAt(st.second - back!!, p); bike.reset(p[0], p[1], p[2]) }
        }
        System.getProperty("nwadv.fuel")?.toDoubleOrNull()?.let { l -> fuel?.litres = l }
        // ... or along a road: "<metres>" on the first road, or "<road>:<metres>".
        System.getProperty("nwadv.startRoadAt")?.split(":")?.let { parts ->
            val road = if (parts.size > 1) parts[0].toIntOrNull() ?: 0 else 0
            val at = parts.last().toDoubleOrNull() ?: return@let
            val p = DoubleArray(3); world.roads[road.coerceIn(0, world.roads.size - 1)].line.pointAt(at, p); bike.reset(p[0], p[1], p[2])
        }
        // Otherwise pick up where the rider left off on this route last time.
        if (System.getProperty("nwadv.startAt") == null && System.getProperty("nwadv.startRoadAt") == null) resumeSaved()
        // ... turned by some degrees (to look at the roadside).
        System.getProperty("nwadv.startTurn")?.toDoubleOrNull()?.let { bike.reset(bike.x, bike.y, bike.yaw + Math.toRadians(it)) }
        rebase(true)
        startGroup()
        banner = if (resumed) "${world.name}\nPicking up where you left off" else world.name; bannerTimer = 4.0
        // Development: screenshots without the route title and load notes.
        if (System.getProperty("nwadv.cleanHud") != null) { bannerTimer = 0.0; notesTimer = 0.0 }
    }

    private fun rebase(force: Boolean) {
        val e = bike.x; val n = bike.y
        if (force || abs(e - originE) > 512 || abs(n - originN) > 512) {
            originE = floor(e / 256) * 256; originN = floor(n / 256) * 256
        }
    }

    override fun resize(width: Int, height: Int) {
        cam.viewportWidth = width.toFloat(); cam.viewportHeight = height.toFloat()
    }

    override fun render(delta: Float) {
        val dt = delta.coerceAtMost(0.05f)
        val ui = game.ui
        if (Gdx.input.isKeyJustPressed(Input.Keys.ESCAPE) || Gdx.input.isKeyJustPressed(Input.Keys.BACK)) { if (viewing) endView() else paused = !paused }
        // Development: straight into the view when there's one (desktop --view pan|wide).
        devView?.let { m -> if (!viewing && time > 1f) (viewSpot() ?: world.ground.scenery.landmarks.minByOrNull { kotlin.math.hypot(it.x - bike.x, it.y - bike.y) }
            ?.takeIf { kotlin.math.hypot(it.x - bike.x, it.y - bike.y) < 300 })?.let { startView(it); viewWide = m == "wide"; if (m == "photo") { photo = true; viewSnap = true }; devView = null } }
        if (Gdx.input.isKeyJustPressed(Input.Keys.V)) { if (viewing) endView() else viewSpot()?.let { startView(it) } }
        if (Gdx.input.isKeyJustPressed(Input.Keys.C)) cycleCamera()
        if (Gdx.input.isKeyJustPressed(Input.Keys.P)) autoRide = !autoRide
        if (Gdx.input.isKeyJustPressed(Input.Keys.L)) toggleLights()
        if (Gdx.input.isKeyJustPressed(Input.Keys.M)) gps.zoom = if (gps.zoom > 2000) 300f else gps.zoom * 2
        if (Gdx.input.isKeyJustPressed(Input.Keys.BACKSPACE)) respawn()

        // --- simulate ---------------------------------------------------------------------
        controls.update(ui, dt)
        if (!paused) {
            // Off the bike looking around: it stays put on the brakes.
            if (viewing) controls.input.apply { throttle = 0.0; frontBrake = 0.4; rearBrake = 0.3; steer = 0.0 }
            else if (autoRide) {
                autopilot.speedCap = group?.playerCap(tracker.along, bike.forwardSpeed) ?: Double.MAX_VALUE
                autopilot.drive(bike, settings.assists, controls.input)
            }
            bike.update(dt.toDouble(), controls.input, settings.assists)
            updateFuel(dt.toDouble())
            tracker.update(bike.x, bike.y, dt.toDouble())
            group?.update(dt.toDouble(), bike, tracker.along)
            gps.recordCrumb(bike.x, bike.y)
            checkLandmarks(dt.toDouble())
            handleCrash(dt.toDouble())
            trackAchievements(dt.toDouble())
            trackHeroes(dt.toDouble())
            saveTimer += dt
            if (saveTimer > 15) saveRide()
        }

        audio.rpm = bike.rpm.toFloat()
        audio.throttle = controls.input.throttle.toFloat()
        audio.speed = bike.speed.toFloat()
        audio.slip = maxOf(bike.slipF, bike.slipR).toFloat()
        audio.surface = com.northwoodsadv.ride.audio.SurfaceSound.of(bike.surfaceF, bike.airborne)
        audio.muted = paused
        audio.firing = bike.engineFired
        group?.let { g ->
            for ((i, r) in g.riders.withIndex()) {
                val v = groupVoices[i]
                val d = kotlin.math.hypot(r.bike.x - bike.x, r.bike.y - bike.y)
                // Loud alongside, a drone at a hundred metres, gone past a few hundred.
                v.gain = if (!r.joined || r.bike.crash != null || g.parked) 0f else (6.0 / maxOf(d, 6.0) * (1 - Noise.smoothstep(250.0, 400.0, d))).toFloat() * 0.8f
                v.rpm = r.bike.rpm.toFloat(); v.throttle = r.input.throttle.toFloat(); v.speed = r.bike.speed.toFloat()
                v.surface = com.northwoodsadv.ride.audio.SurfaceSound.of(r.bike.surfaceF, r.bike.airborne)
            }
        }

        // --- 3D -----------------------------------------------------------------------------
        rebase(false)
        bikeRenderer.chassisTransform(bike, originE, originN, baseH, bikeM)
        // Clearer air and a longer view at an overlook or a summit (and while taking in the view).
        vista += ((if (viewing || nearVista()) 1f else 0f) - vista) * (1 - kotlin.math.exp(-dt * 0.8f))
        val viewDist = 4500.0 + 6000.0 * vista
        if (viewing) { viewCamera(dt); chunks.update(bike.x, bike.y, viewDist) }
        else {
            chase.update(dt, bike, world.ground, originE, originN, baseH, bikeM)
            chunks.update(chase.worldE, chase.worldN, viewDist)
        }
        cam.far = (viewDist + 1500).toFloat(); cam.update()

        group?.let { g ->
            gps.friends.clear()
            for (r in g.riders) if (r.joined) gps.friends.add(r.bike.x.toFloat(), r.bike.y.toFloat())
        }
        if (gpsOnBike) drawNavTexture(dt)
        if (!paused) day.update(dt.toDouble())
        val sky = day.skyTop; val haze = day.haze; val sun = day.lightDir
        Gdx.gl.glClearColor(sky[0], sky[1], sky[2], 1f)
        Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT or GL20.GL_DEPTH_BUFFER_BIT)
        time += dt
        if (!paused) { wake.update(dt.toDouble(), bike); fallsFx.update(dt.toDouble()) }
        // Shade under the canopy, eased so riding into a tunnel of trees darkens gradually.
        world.ground.sample(bike.x, bike.y, lightSample, false)
        val lightHere = if (lightSample.road >= 0) Canopy.light(world.ground, world.ground.roads[lightSample.road], lightSample.along, lightSample.lateral, bike.x, bike.y) else 1.0
        bikeLight += (lightHere.toFloat() - bikeLight) * (1 - kotlin.math.exp(-dt * 3f))

        // Sky first, behind everything.
        Gdx.gl.glDisable(GL20.GL_DEPTH_TEST)
        skyShader.bind()
        skyShader.setUniformMatrix("u_invProjView", cam.invProjectionView)
        skyShader.setUniformf("u_sunDir", sun[0], sun[1], sun[2])
        skyShader.setUniformf("u_sunCol", day.lightColor[0], day.lightColor[1], day.lightColor[2])
        skyShader.setUniformf("u_ambCol", day.ambient[0], day.ambient[1], day.ambient[2])
        skyShader.setUniformf("u_sunPos", day.sunDir[0], day.sunDir[1], day.sunDir[2])
        skyShader.setUniformf("u_moonDir", day.moonDir[0], day.moonDir[1], day.moonDir[2])
        skyShader.setUniformf("u_stars", day.stars)
        skyShader.setUniformf("u_fogColor", haze[0], haze[1], haze[2])
        skyShader.setUniformf("u_skyTop", sky[0], sky[1], sky[2])
        skyShader.setUniformf("u_time", time)
        skyQuad.render(skyShader, GL20.GL_TRIANGLES)

        Gdx.gl.glEnable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glDepthFunc(GL20.GL_LEQUAL)
        Gdx.gl.glDisable(GL20.GL_BLEND)
        shader.bind()
        shader.setUniformMatrix("u_projView", cam.combined)
        shader.setUniformf("u_useModel", 0f)
        shader.setUniformf("u_sunDir", sun[0], sun[1], sun[2])
        shader.setUniformf("u_sunCol", day.lightColor[0], day.lightColor[1], day.lightColor[2])
        shader.setUniformf("u_ambCol", day.ambient[0], day.ambient[1], day.ambient[2])
        setHeadlight()
        shader.setUniformf("u_camPos", cam.position)
        shader.setUniformf("u_fogColor", haze[0], haze[1], haze[2])
        shader.setUniformf("u_skyTop", sky[0], sky[1], sky[2])
        shader.setUniformf("u_fogDensity", 1f / (2600f + 3400f * vista))
        val dim = 0.25f + 0.75f * (1 - day.darkness)
        shader.setUniformf("u_canopy", canopy[0] * dim, canopy[1] * dim, canopy[2] * dim)
        shader.setUniformf("u_canopyRange", 150f, 330f)
        shader.setUniformf("u_detail", 1f)
        shader.setUniformf("u_time", time)
        shader.setUniformf("u_light", 1f)
        chunks.render(shader, cam, originE, originN)
        Gdx.gl.glEnable(GL20.GL_CULL_FACE)
        shader.setUniformf("u_light", bikeLight)
        val gat = gathering
        if (viewing && gat != null) drawGathering(gat)
        else bikeRenderer.render(shader, bike, originE, originN, baseH, world.ground.height(bike.x, bike.y))
        if (!(viewing && gat != null)) group?.let { g ->
            for ((i, r) in g.riders.withIndex()) {
                if (!r.joined) continue
                val dx = r.bike.x - bike.x; val dy = r.bike.y - bike.y
                if (dx * dx + dy * dy > 900.0 * 900.0) continue
                groupLooks[i].render(shader, r.bike, originE, originN, baseH, world.ground.height(r.bike.x, r.bike.y))
            }
        }
        shader.setUniformf("u_light", 1f)
        Gdx.gl.glDisable(GL20.GL_CULL_FACE)
        if (gpsOnBike) drawNavScreen()
        chunks.renderWater(shader, cam, originE, originN)
        wake.render(shader, originE, originN, baseH)
        fallsFx.render(shader, cam.position.x + originE, -cam.position.z + originN, originE, originN, baseH)
        Gdx.gl.glDisable(GL20.GL_DEPTH_TEST)

        // --- HUD ----------------------------------------------------------------------------
        if (viewing) drawViewHud(dt) else if (!noHud) drawHud(dt)
        ui.endFrame()
    }

    // --- Adventure mode: fuel ---------------------------------------------------------------

    private fun updateFuel(dt: Double) {
        val f = fuel ?: return
        val moved = kotlin.math.hypot(bike.x - fuelLastX, bike.y - fuelLastY)
        fuelLastX = bike.x; fuelLastY = bike.y
        f.update(dt, bike, if (moved < 50) moved else 0.0) // (not a reset's jump)
        val st = filling ?: return
        // Filling: the pump runs about 8 litres a minute, sped up with the day.
        if (bike.speed > 0.8 || kotlin.math.hypot(bike.x - st.x, bike.y - st.y) > FILL_REACH) { endFill(); return }
        val add = minOf(f.capacity - f.litres, FILL_RATE * dt)
        f.litres += add; filled += add
        if (f.litres >= f.capacity - 1e-6) endFill()
    }

    /** The gas station whose pumps the bike is stopped at, if any. */
    private fun atPumps(): com.northwoodsadv.ride.world.FuelStop? {
        if (bike.speed > 0.8 || bike.crash != null || viewing) return null
        return stations.firstOrNull { (st, _) -> kotlin.math.hypot(bike.x - st.x, bike.y - st.y) < FILL_REACH }?.first
    }

    /** Distance (m) along the route to the next gas station ahead, or null. */
    private fun nextStation(): Double? = stations.map { it.second - tracker.along }.filter { it > -20 }.minOrNull()?.coerceAtLeast(0.0)

    private fun endFill() {
        val st = filling ?: return
        filling = null
        if (filled < 0.05) return
        val gal = filled / com.northwoodsadv.ride.physics.Fuel.US_GALLON
        banner = "%s at %s: %s".format(fuelGauge.volume(filled), st.name, "$%.2f".format(java.util.Locale.US, gal * st.price))
        bannerTimer = 4.0
        filled = 0.0
    }

    /** A clubmate rides out with a can: a gallon in the tank, and some time gone by waiting. */
    private fun callForFuel(f: com.northwoodsadv.ride.physics.Fuel) {
        f.litres += CAN_LITRES
        day.hours = (day.hours + CAN_WAIT_HOURS) % 24.0
        banner = "A clubmate brought a can: ${fuelGauge.volume(CAN_LITRES)} (%d min later)".format((CAN_WAIT_HOURS * 60).toInt())
        bannerTimer = 4.5
    }

    private fun drawFuelActions(f: com.northwoodsadv.ride.physics.Fuel) {
        val ui = game.ui; val u = ui.u
        val bw = u * 22f; val bh = u * 5f
        val y = ui.h * 0.45f - bh - u * 1.2f
        val st = atPumps()
        if (filling != null) {
            val label = "Filling: " + fuelGauge.volume(filled) + " ($%.2f)".format(java.util.Locale.US, filled / com.northwoodsadv.ride.physics.Fuel.US_GALLON * (filling?.price ?: 0.0))
            if (ui.button(label, (ui.w - bw) / 2, y, bw, bh, active = true)) endFill()
        } else if (st != null && f.litres < f.capacity - 0.2) {
            val price = if (settings.imperial) "$%.2f/gal".format(java.util.Locale.US, st.price)
                else "$%.2f/L".format(java.util.Locale.US, st.price / com.northwoodsadv.ride.physics.Fuel.US_GALLON)
            if (ui.button("Fill up  $price", (ui.w - bw) / 2, y, bw, bh, active = true)) { filling = st; filled = 0.0 }
        } else if (f.empty && bike.speed < 0.5 && bike.crash == null) {
            if (ui.button("Call a clubmate for fuel", (ui.w - bw) / 2, y, bw, bh, active = true)) callForFuel(f)
        }
    }

    // --- saving where the rider left off ---------------------------------------------------

    private var saveTimer = 0.0

    private fun resumeSaved() {
        val key = game.routeKey ?: return
        val save = settings.rideSave(key) ?: return
        if (save.routeHash != game.routeHash) return // the file changed: start afresh
        val x = world.proj.east(save.lon); val y = world.proj.north(save.lat)
        if (world.ground.scenery.solidAt(x, y, 1.5) != null) return
        bike.reset(x, y, save.heading)
        bike.odometer = save.odometer
        tracker.resumeAt(save.along)
        if (!save.hours.isNaN()) day.hours = save.hours
        if (!save.fuel.isNaN()) fuel?.litres = save.fuel
        safeX = x; safeY = y; safeHeading = save.heading
        resumed = true
    }

    /** Remember this spot on the route: the last place the bike was upright and moving. */
    private fun saveRide() {
        val key = game.routeKey ?: return
        if (tracker.finished) { settings.setRideSave(key, null); return }
        settings.setRideSave(key, com.northwoodsadv.ride.RideSave(world.proj.lat(safeY), world.proj.lon(safeX), safeHeading,
            tracker.along, bike.odometer, game.routeHash, day.hours, fuel?.litres ?: Double.NaN))
        saveTimer = 0.0
    }

    private fun clearRideSave() { game.routeKey?.let { settings.setRideSave(it, null) } }

    private fun trackAchievements(dt: Double) {
        if (autoRide || bike.crash != null) { achievements.interrupt(); return }
        val gs = bike.sampleF
        val classVI = gs.road >= 0 && gs.roadBlend > 0.5 && world.roads[gs.road].spec.isClassVI
        unlocked(achievements.update(dt, bike.speed, bike.waterDepth > 0.03, classVI, game.ownRoute,
            night = day.darkness > 0.5, airborne = bike.airborne))
    }

    private fun unlocked(list: List<com.northwoodsadv.ride.progress.Achievement>) {
        for (a in list) unlockedQueue += Card("Achievement unlocked: ${a.title}", "${a.story}. ${a.paintName} paint unlocked.", GOLD)
    }

    /** Hero sections: started, cleared (and milestones), or failed. */
    private fun trackHeroes(dt: Double) {
        val gs = bike.sampleR
        val road = if (gs.road >= 0) world.roads[gs.road] else null
        val speedAlong = bike.vx * kotlin.math.cos(gs.roadHeading) + bike.vy * kotlin.math.sin(gs.roadHeading)
        when (val e = heroes.update(dt, road, gs.along, gs.lateral, speedAlong, bike.crash != null, autoRide)) {
            is com.northwoodsadv.ride.progress.HeroTracker.Event.Cleared -> {
                unlockedQueue += Card("Hero section cleared!", "${settings.distance(e.hero.length)} of the worst this trail has, done clean. Hero sections cleared: ${e.total}.", HERO)
                e.milestone?.let { unlockedQueue += Card("Achievement unlocked: ${it.title}", "${it.story}.", GOLD) }
                unlocked(achievements.heroResult(cleared = true))
            }
            is com.northwoodsadv.ride.progress.HeroTracker.Event.Failed -> {
                unlockedQueue += Card("Hero section failed", "${e.reason}. Ride back to either end to try it again.", FAIL)
                achievements.heroResult(cleared = false)
            }
            else -> {}
        }
    }

    private fun checkLandmarks(dt: Double) {
        landmarkTimer -= dt
        if (landmarkTimer > 0) return
        for (l in world.ground.scenery.landmarks) {
            if (l in announced) continue
            // Places are announced as you ride into them; summits from the road over the top.
            val reach = when (l.kind) { "Town" -> 450.0; "Village" -> 300.0; "Summit" -> 200.0; "Scenic view" -> 160.0; else -> 110.0 }
            if ((l.x - bike.x) * (l.x - bike.x) + (l.y - bike.y) * (l.y - bike.y) < reach * reach) {
                announced += l; landmark = l; landmarkTimer = 5.0
                break
            }
        }
    }

    private fun handleCrash(dt: Double) {
        val crash = bike.crash
        if (crash != null) {
            if (!wasCrashed) { game.platform.vibrate(350); banner = crash.message; bannerTimer = 3.0 }
            wasCrashed = true
            crashTimer += dt
            if (crashTimer > 2.6) respawn()
            return
        }
        wasCrashed = false
        if (bike.lastImpact > 6) game.platform.vibrate(40)
        safeTimer += dt
        if (safeTimer > 2 && abs(bike.lean) < 0.45 && bike.speed > 1.5 && !bike.airborne) {
            safeTimer = 0.0; safeX = bike.x; safeY = bike.y; safeHeading = bike.yaw
        }
    }

    /** Back on the route a little behind where you went down (or the last safe spot if lost). */
    private fun respawn() {
        crashTimer = 0.0
        val p = DoubleArray(3)
        val solids = world.ground.scenery
        if (tracker.offRoute < 60) {
            // A few metres back along the route, further if that's inside something solid.
            var at = (tracker.along - 12).coerceAtLeast(0.0)
            world.route.pointAt(at, p)
            while (solids.solidAt(p[0], p[1], 1.5) != null && at > 0 && tracker.along - at < 150) { at = (at - 6).coerceAtLeast(0.0); world.route.pointAt(at, p) }
            val ahead = DoubleArray(3); world.route.pointAt(at + 6, ahead)
            bike.reset(p[0], p[1], kotlin.math.atan2(ahead[1] - p[1], ahead[0] - p[0]))
        } else if (solids.solidAt(safeX, safeY, 1.5) == null) bike.reset(safeX, safeY, safeHeading)
        else {
            world.route.project(bike.x, bike.y, 0.0, Double.MAX_VALUE, p)
            val s0 = p[0]; world.route.pointAt(s0, p)
            val ahead = world.route.pointAt(s0 + 6, DoubleArray(3))
            bike.reset(p[0], p[1], kotlin.math.atan2(ahead[1] - p[1], ahead[0] - p[0]))
        }
        chase.snap()
        group?.playerRespawned(tracker.along)
    }

    /** The group ride chosen on the setup screen, formed up around wherever the ride begins. */
    private fun startGroup() {
        val n = settings.groupRiders
        if (n <= 0) return
        // The other club bikes first, each rider in a different paint where there's a choice.
        val bikes = com.northwoodsadv.ride.bikes.Bikes.all
        val order = bikes.filter { it.id != model.id } + model
        val rnd = java.util.Random(world.route.length.toLong())
        val used = HashMap<String, Int>()
        val models = (0 until n).map { i ->
            val m = order[i % order.size]
            val k = used.merge(m.id, 1, Int::plus)!! - 1
            val paints = m.paints
            m to if (paints.isEmpty()) null else paints[(k + rnd.nextInt(paints.size)) % paints.size].id
        }
        val g = com.northwoodsadv.ride.group.GroupRide(world.route, world.ground, models, settings.groupSlot.coerceIn(0, n), world.route.project(bike.x, bike.y)[0], rnd.nextLong(), settings.groupPace, world.ground.scenery.landmarks)
        for ((i, mp) in models.withIndex()) groupLooks += BikeRenderer(mp.first.spec, mp.first.look(com.northwoodsadv.ride.render.Detail.RIDE, mp.second), HELMETS[(i + 1) % HELMETS.size])
        for (i in models.indices) figures += com.northwoodsadv.ride.render.RiderFigure(HELMETS[(i + 1) % HELMETS.size])
        groupVoices.clear()
        for ((m, _) in models) groupVoices += com.northwoodsadv.ride.audio.RideAudio.Voice().apply { engine = m.sound }
        audio.voices = groupVoices.toList()
        autopilot.style = settings.groupPace // the demo ride keeps the group's pace
        Gdx.app.log("group", "${g.stops.size} stops: " + g.stops.joinToString { "%s %s at %.1f mi".format(it.kind, it.name, it.along / 1609.344) })
        group = g
    }

    private fun toggleLights() { settings.headlights = !settings.headlights; settings.save() }

    /** The bike's beam, from its lamps along the bike's heading, dipped a little. */
    private val othPos = FloatArray(12); private val othDir = FloatArray(12); private val othCol = FloatArray(16); private val othCone = FloatArray(8)
    private val othM = Matrix4()

    /** The group's lights: on whenever it's getting dark, nearest riders first (the shader takes four). */
    private fun setGroupLights() {
        othCol.fill(0f)
        val g = group
        if (g != null && day.darkness > 0.05f && !g.parked) {
            var k = 0
            for ((i, r) in g.riders.withIndex().sortedBy { (_, r) -> (r.bike.x - bike.x).let { it * it } + (r.bike.y - bike.y).let { it * it } }) {
                if (k == 4) break
                if (!r.joined || r.bike.crash != null) continue
                val look = groupLooks[i]
                val hl = look.look.headlight
                look.chassisTransform(r.bike, originE, originN, baseH, othM)
                headPos.set(hl.x, hl.y, 0f).mul(othM)
                headDir.set(1f, -0.07f, 0f).rot(othM).nor()
                othPos[k * 3] = headPos.x; othPos[k * 3 + 1] = headPos.y; othPos[k * 3 + 2] = headPos.z
                othDir[k * 3] = headDir.x; othDir[k * 3 + 1] = headDir.y; othDir[k * 3 + 2] = headDir.z
                val c = hl.color
                othCol[k * 4] = ((c shr 16) and 255) / 255f; othCol[k * 4 + 1] = ((c shr 8) and 255) / 255f; othCol[k * 4 + 2] = (c and 255) / 255f
                othCol[k * 4 + 3] = hl.power * day.darkness * 2.2f
                val spread = Math.toRadians(hl.spreadDeg.toDouble())
                othCone[k * 2] = kotlin.math.cos(spread * 0.45).toFloat(); othCone[k * 2 + 1] = kotlin.math.cos(spread).toFloat()
                k++
            }
        }
        shader.setUniform3fv("u_othPos", othPos, 0, 12)
        shader.setUniform3fv("u_othDir", othDir, 0, 12)
        shader.setUniform4fv("u_othCol", othCol, 0, 16)
        shader.setUniform2fv("u_othCone", othCone, 0, 8)
    }

    private fun setHeadlight() {
        setGroupLights()
        val on = settings.headlights
        shader.setUniformf("u_headPow", if (on) headlight.power * day.darkness * 2.2f else 0f)
        if (!on) return
        headPos.set(headlight.x, headlight.y, 0f).mul(bikeM)
        headDir.set(1f, -0.07f, 0f).rot(bikeM).nor()
        shader.setUniformf("u_headPos", headPos)
        shader.setUniformf("u_headDir", headDir)
        val spread = Math.toRadians(headlight.spreadDeg.toDouble())
        shader.setUniformf("u_headCone", kotlin.math.cos(spread * 0.45).toFloat(), kotlin.math.cos(spread).toFloat())
        val c = headlight.color
        shader.setUniformf("u_headCol", ((c shr 16) and 255) / 255f, ((c shr 8) and 255) / 255f, (c and 255) / 255f)
    }

    private fun cycleCamera() {
        val all = CameraMode.entries
        chase.mode = all[(all.indexOf(chase.mode) + 1) % all.size]
        settings.camera = chase.mode; settings.save()
    }

    /** Draw the moving map into the bike's nav-screen texture, laid out for that screen's size. */
    private fun drawNavTexture(dt: Float) {
        val fb = navTex ?: return
        val ui = game.ui
        val fw = fb.width.toFloat(); val fh = fb.height.toFloat()
        fb.begin()
        Gdx.gl.glClearColor(0.05f, 0.06f, 0.07f, 1f)
        Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT)
        // Big type for a small screen seen from the saddle: ~12 text lines on the short side.
        val tu = minOf(fw, fh) / 15f
        ui.pushTarget(fw, fh, tu)
        gps.draw(ui, bike, tu * 0.5f, tu * 0.5f, fw - tu, fh - tu, dt, compact = true)
        ui.popTarget()
        fb.end()
    }

    /** The map on the phone / GPS, lit by its own backlight, in the 3D scene. */
    private fun drawNavScreen() {
        val region = navRegion ?: return
        val ns = bikeRenderer.navScreen ?: return
        bikeRenderer.navTransform(navM) ?: return
        navBatch.projectionMatrix = cam.combined
        navBatch.transformMatrix = navM
        navBatch.begin()
        navBatch.draw(region, 0f, 0f, ns.width, ns.height)
        navBatch.end()
        Gdx.gl.glDepthMask(true)
        Gdx.gl.glDisable(GL20.GL_BLEND)
        shader.bind()
    }

    private fun drawHud(dt: Float) {
        val ui = game.ui
        val u = ui.u
        ui.begin()
        // GPS on the "handlebar" (top right), collapsible.
        val gw = ui.w * 0.31f; val gh = ui.h * 0.50f
        val gx = ui.w - gw - u * 1.5f
        val zb = u * 4.2f
        if (gpsOnBike) {
            // The map is on the bike's own screen; keep just the zoom buttons.
            if (ui.button("+", ui.w - zb - u * 1.5f, ui.h - u * 1.5f - zb, zb, zb)) gps.zoom = (gps.zoom / 1.6f).coerceAtLeast(150f)
            if (ui.button("-", ui.w - zb - u * 1.5f, ui.h - u * 2.5f - zb * 2, zb, zb)) gps.zoom = (gps.zoom * 1.6f).coerceAtMost(8000f)
        } else if (settings.gpsCollapsed) {
            val cw = ui.w * 0.26f
            gps.drawCompact(ui, bike, ui.w - cw - u * 1.5f, ui.h - u * 1.5f, cw, dt)
            if (ui.button("Map", ui.w - cw - u * 2.7f - zb * 2f, ui.h - u * 1.5f - zb, zb * 2f, zb)) { settings.gpsCollapsed = false; settings.save() }
        } else {
            gps.draw(ui, bike, gx, ui.h - gh - u * 1.5f, gw, gh, dt)
            if (ui.button("Hide", gx - zb * 2f - u * 1.2f, ui.h - u * 1.5f - zb, zb * 2f, zb)) { settings.gpsCollapsed = true; settings.save() }
            if (ui.button("+", gx - zb - u * 1.2f, ui.h - u * 2.5f - zb * 2, zb, zb)) gps.zoom = (gps.zoom / 1.6f).coerceAtLeast(150f)
            if (ui.button("-", gx - zb - u * 1.2f, ui.h - u * 3.5f - zb * 3, zb, zb)) gps.zoom = (gps.zoom * 1.6f).coerceAtMost(8000f)
        }
        // In the helmet view the cockpit is at the bottom of the screen, so the readout moves up.
        val clock = day.clock(settings.imperial)
        if (gpsOnBike) dash.draw(ui, bike, settings.assists, ui.w - u * 27.5f, ui.h - u * 10.7f, clock, settings.headlights)
        else dash.draw(ui, bike, settings.assists, if (game.platform.isTouchDevice) ui.w / 2 - u * 6f else ui.w / 2, u * 1.2f, clock, settings.headlights)
        fuel?.let { f ->
            // Above the dash and the clock's tab on top of it (or below the dash up in the helmet view).
            val dashH = u * 1.6f + (ui.lineHeight() + u * 0.3f) * 2 + u * 0.6f + u * 0.3f + ui.lineHeight() + u * 0.6f
            val gh = fuelGauge.height(ui)
            if (gpsOnBike) fuelGauge.draw(ui, f, ui.w - u * 27.5f, ui.h - u * 10.7f - gh - u * 0.4f, nextStation(), time)
            else fuelGauge.draw(ui, f, if (game.platform.isTouchDevice) ui.w / 2 - u * 6f else ui.w / 2, u * 1.2f + dashH + u * 0.4f, nextStation(), time)
        }
        controls.draw(ui)

        // Buttons along the top left.
        val bw = u * 8.5f; val bh = u * 4.2f
        var bx = u * 1.5f; val by = ui.h - bh - u * 1.5f
        if (ui.button("Menu", bx, by, bw, bh)) paused = !paused
        bx += bw + u
        if (ui.button(chase.mode.label, bx, by, bw, bh)) cycleCamera()
        bx += bw + u
        if (ui.button("Stand", bx, by, bw, bh, active = controls.standToggle)) controls.standToggle = !controls.standToggle
        bx += bw + u
        if (ui.button("Auto", bx, by, bw, bh, active = autoRide)) autoRide = !autoRide
        bx += bw + u
        if (ui.button("Lights", bx, by, bw, bh, active = settings.headlights)) toggleLights()
        if (!settings.assists.autoShift) {
            val sx = ui.w - u * 8f
            if (ui.button("Gear +", sx, ui.h * 0.48f + u * 9f, u * 6.5f, u * 4.2f)) controls.input.shiftUp = true
            if (ui.button("Gear -", sx - u * 7.7f, ui.h * 0.48f + u * 9f, u * 6.5f, u * 4.2f)) controls.input.shiftDown = true
        }

        // Messages.
        bannerTimer -= dt
        val msgW = ui.w - gw - u * 12f
        var my = ui.h - u * 8.5f
        if (autoRide && System.getProperty("nwadv.cleanHud") == null) { ui.text("AUTO-RIDE demo: press Auto to take over", u * 1.5f, my, Ui2.AUTO, Align.left, ui.font, msgW); my -= u * 3f }
        group?.let { g ->
            ui.text("GROUP  " + RideSetupScreen.placeName(g.playerSlot, g.riders.size) + " of ${g.size}", u * 1.5f, my, Ui2.GROUP, Align.left, ui.font, msgW); my -= u * 3f
            g.notice?.let { ui.text(it, u * 1.5f, my, Color.WHITE, Align.left, ui.font, msgW); my -= u * 3f }
        }
        if (bannerTimer > 0) banner?.let { ui.text(it, 0f, ui.h * 0.66f, Color.WHITE, Align.center, ui.big, ui.w) }
        val lm = landmark
        if (landmarkTimer > 0 && lm != null) {
            // A plaque-style card: what it is, and its name.
            val a = minOf(1f, landmarkTimer.toFloat() / 0.6f, (5f - landmarkTimer.toFloat()) / 0.4f).coerceIn(0f, 1f)
            val cw = minOf(ui.w * 0.5f, u * 46f); val ch = u * 6.4f
            val cx = (ui.w - cw) / 2; val cy = ui.h * 0.27f + if (fuel != null) fuelGauge.height(ui) + u * 0.4f else 0f
            ui.rect(cx, cy, cw, ch, Color(0.12f, 0.24f, 0.16f, 0.85f * a))
            ui.rect(cx + u * 0.35f, cy + u * 0.35f, cw - u * 0.7f, ch - u * 0.7f, Color(0.85f, 0.8f, 0.6f, 0.25f * a))
            ui.text(lm.kind.uppercase(), cx, cy + ch - u * 0.9f, Color(0.9f, 0.85f, 0.6f, a), Align.center, ui.font, cw)
            ui.text(lm.name, cx, cy + ch - u * 3.1f, Color(1f, 1f, 1f, a), Align.center, ui.font, cw)
        }
        notesTimer -= dt
        if (notesTimer > 0) {
            for (n in world.notes) {
                val th = ui.textHeight(n, msgW - u * 1.4f) + u * 1.4f
                ui.rect(u * 1.5f, my - th, msgW, th, Ui.PANEL)
                ui.text(n, u * 2.2f, my - u * 0.6f, Color(1f, 0.85f, 0.5f, 1f), Align.left, ui.font, msgW - u * 1.4f, true)
                my -= th + u * 0.6f
            }
        }
        // Achievement unlocked: a small card at the top, one at a time.
        if (unlockTimer <= 0 && unlockedQueue.isNotEmpty()) { unlockTimer = 6.0; game.platform.vibrate(80) }
        // In a hero section: its name and how far through you are.
        var cardTop = ui.h - u * 11f
        heroes.active?.let { h ->
            val bw = minOf(ui.w * 0.4f, u * 30f); val bh = u * 3.4f
            val bx = (ui.w - bw) / 2; val by = cardTop - bh
            ui.rect(bx, by, bw, bh, Color(0.08f, 0.08f, 0.1f, 0.85f))
            ui.text("HERO SECTION  ${settings.distance(h.length * (1 - heroes.progress).coerceIn(0.0, 1.0))} to go", bx, by + bh - u * 0.6f, HERO, Align.center, ui.font, bw)
            ui.rect(bx + u, by + u * 0.6f, bw - u * 2, u * 0.6f, Color(0.25f, 0.25f, 0.25f, 1f))
            ui.rect(bx + u, by + u * 0.6f, (bw - u * 2) * heroes.progress.toFloat().coerceIn(0f, 1f), u * 0.6f, HERO)
            cardTop = by - u
        }
        val ach = unlockedQueue.firstOrNull()
        if (ach != null && unlockTimer > 0) {
            unlockTimer -= dt
            val a = minOf(1f, unlockTimer.toFloat() / 0.5f, (6f - unlockTimer.toFloat()) / 0.4f).coerceIn(0f, 1f)
            val body = ach.body
            val cw = minOf(ui.w * 0.5f, u * 46f)
            val ch = u * 3.6f + ui.textHeight(body, cw - u * 2) + u * 1.2f
            val cx = (ui.w - cw) / 2; val cy = cardTop - ch
            val col = Color(ach.color.r, ach.color.g, ach.color.b, a)
            ui.rect(cx, cy, cw, ch, Color(0.08f, 0.08f, 0.1f, 0.88f * a))
            ui.rect(cx, cy + ch - u * 0.45f, cw, u * 0.45f, col)
            ui.text(ach.title, cx, cy + ch - u * 1.2f, col, Align.center, ui.font, cw)
            ui.text(body, cx + u, cy + ch - u * 3.6f, Color(0.88f, 0.88f, 0.88f, a), Align.center, ui.font, cw - u * 2, true)
            if (unlockTimer <= 0) unlockedQueue.removeFirst()
        }
        // Stopped somewhere worth a look: get off and enjoy it.
        if (!paused) viewSpot()?.let { spot ->
            val vw = u * 22f; val vh = u * 5f
            if (ui.button("Enjoy the view", (ui.w - vw) / 2, ui.h * 0.45f, vw, vh, active = true)) startView(spot)
        }
        if (!paused) fuel?.let { f -> drawFuelActions(f) }
        if (paused) drawPause()
    }

    // --- enjoying the view ------------------------------------------------------------------

    private var viewing = false
    private var devView: String? = System.getProperty("nwadv.view")
    /** Development: hold the turning view facing the way it starts (desktop --view front). */
    private val holdPan = devView == "front"
    private var viewWide = false
    private var viewSpotNow: Landmark? = null
    private var viewTime = 0f
    private var exitTimer = 0f
    private var viewYaw = 0.0
    private val viewPos = com.badlogic.gdx.math.Vector3()
    private val viewDir = com.badlogic.gdx.math.Vector3()
    private var viewFov = 62f
    private val viewPt = DoubleArray(3)

    /** A sight or place close by while the bike is stopped, or null. */
    private fun viewSpot(): Landmark? {
        if (bike.crash != null || bike.speed > 0.6 || paused) return null
        return world.ground.scenery.landmarks.filter { l ->
            val reach = when (l.kind) { "Town" -> 450.0; "Village" -> 300.0; "Summit" -> 260.0; "Scenic view" -> 220.0; "Waterfall" -> 200.0; else -> 150.0 }
            kotlin.math.hypot(l.x - bike.x, l.y - bike.y) < reach
        }.minByOrNull { kotlin.math.hypot(it.x - bike.x, it.y - bike.y) }
    }

    private fun startView(spot: Landmark) {
        viewing = true; viewWide = false; viewSpotNow = spot; viewTime = 0f; exitTimer = EXIT_SHOWN
        // Face the place itself when it's off down the road; standing at it, face the open side,
        // where the ground falls away furthest.
        val d = kotlin.math.hypot(spot.x - bike.x, spot.y - bike.y)
        viewYaw = if (spot.kind == "Waterfall" && d > 15) kotlin.math.atan2(spot.y - bike.y, spot.x - bike.x) else if (!spot.view.isNaN()) spot.view else if (d > 40) kotlin.math.atan2(spot.y - bike.y, spot.x - bike.x) else (0 until 16).map { it * Math.PI / 8 }.minBy { a ->
            (1..4).sumOf { k -> world.ground.height(bike.x + kotlin.math.cos(a) * k * 120, bike.y + kotlin.math.sin(a) * k * 120, false) }
        }
        viewPos.set(cam.position); viewDir.set(cam.direction); viewFov = cam.fieldOfView
        // Everyone pulls in and parks in a line on the shoulder, and gets off.
        photo = false; photoSwitch = -1f
        val riders = group?.riders?.filter { it.joined && it.bike.crash == null && kotlin.math.hypot(it.bike.x - bike.x, it.bike.y - bike.y) < 600 }.orEmpty()
        gatherRiders = riders.map { group!!.riders.indexOf(it) }
        val g = com.northwoodsadv.ride.group.Gathering(world.route, world.ground, spot,
            listOf(doubleArrayOf(bike.x, bike.y, bike.yaw)) + riders.map { doubleArrayOf(it.bike.x, it.bike.y, it.bike.yaw) },
            listOf(group?.playerSlot ?: 0) + riders.map { it.slot })
        gathering = g
        Gdx.app.log("view", g.debug)
        group?.park()
        // The bike itself goes where it's parked (drawn rolling in there).
        val pk = g.parkBikes[0]
        bike.reset(pk.x, pk.y, pk.yaw)
        wideCamera(g)
    }

    private fun endView() {
        viewing = false
        // Back on: the group re-forms on the road around you.
        if (gathering != null) group?.unpark(world.route.project(bike.x, bike.y)[0])
        gathering = null; photo = false
        chase.snap()
    }

    // --- parked up, and the group photo --------------------------------------------------------

    private var gathering: com.northwoodsadv.ride.group.Gathering? = null
    /** Which of the group's riders are in [gathering] (after the player), by index in the group. */
    private var gatherRiders: List<Int> = emptyList()
    private var photo = false
    /** Seconds into the fade through black to or from the photo (-1: not fading). */
    private var photoSwitch = -1f
    private var photoTime = 0f
    /** Put the view camera straight where it's going next frame (behind the fade). */
    private var viewSnap = false
    private val gatherM = Matrix4()
    private val wideAt = DoubleArray(2)
    private var wideHigh = false

    /** Up behind the bike, away from the sight, where trees don't block the view of it. */
    private fun wideCamera(g: com.northwoodsadv.ride.group.Gathering) {
        val ax = bike.x; val ay = bike.y
        val dirF = kotlin.math.atan2(g.focusY - ay, g.focusX - ax)
        val t = com.northwoodsadv.ride.world.Obstacles.Tree()
        var best = Double.MAX_VALUE
        for (back in doubleArrayOf(WIDE_BACK, WIDE_BACK * 0.75, WIDE_BACK * 1.3)) for (off in doubleArrayOf(0.0, 0.35, -0.35, 0.7, -0.7, 1.05, -1.05, 1.4, -1.4)) {
            val cx = ax - kotlin.math.cos(dirF + off) * back; val cy = ay - kotlin.math.sin(dirF + off) * back
            var cost = kotlin.math.abs(off) * 1.5 + kotlin.math.abs(back - WIDE_BACK) * 0.05
            // A tree crown round the camera, or between it and the bikes, gets in the way.
            // (Along the way to the bikes, and on towards the sight.)
            val fd = kotlin.math.hypot(g.focusX - ax, g.focusY - ay).coerceAtLeast(1e-6)
            val aimX = ax + (g.focusX - ax) * minOf(fd, 30.0) / fd; val aimY = ay + (g.focusY - ay) * minOf(fd, 30.0) / fd
            for (k in 0..9) {
                val f = (k % 5) / 5.0 * 0.8
                val ex = if (k < 5) ax else aimX; val ey = if (k < 5) ay else aimY
                val px = cx + (ex - cx) * f; val py = cy + (ey - cy) * f
                // (Trees by a road lean out over it, so count them wider.)
                com.northwoodsadv.ride.world.Obstacles.forEachTree(world.ground, px - 14, py - 14, px + 14, py + 14, t) { tr ->
                    val reach = 2.0 + tr.height * if (world.ground.roadClearance(tr.x, tr.y) < 12) 0.6 else 0.32
                    if (kotlin.math.hypot(tr.x - px, tr.y - py) < reach) cost += if (k == 0 || k == 5) 4.0 else 1.0
                }
                if (world.ground.scenery.solidAt(px, py, 4.0) != null) cost += 2.0
                // Under the trees closing over the road.
                world.ground.sample(px, py, lightSample, false)
                world.ground.roads.getOrNull(lightSample.road)?.let { rd ->
                    if (kotlin.math.abs(lightSample.lateral) < rd.halfWidth + 10) cost += 3.0 * com.northwoodsadv.ride.world.Canopy.tunnel(rd, lightSample.along)
                }
            }
            if (cost < best) { best = cost; wideAt[0] = cx; wideAt[1] = cy }
        }
        // In the woods there's no clear spot down low: up over the treetops instead.
        wideHigh = best > 3.0
        Gdx.app.log("view", "wide camera %.1f m from the bike, cost %.1f%s".format(kotlin.math.hypot(wideAt[0] - ax, wideAt[1] - ay), best, if (wideHigh) ", up over the trees" else ""))
    }

    /** Each bike rolling in to park, then on its stand with its rider beside it; or the photo line-up. */
    private fun drawGathering(g: com.northwoodsadv.ride.group.Gathering) {
        for (i in 0 until g.size) {
            val look = if (i == 0) bikeRenderer else groupLooks[gatherRiders[i - 1]]
            val fig = if (i == 0) figures[0] else figures[gatherRiders[i - 1] + 1]
            if (photo) {
                val b = g.photoBikes[i]; val r = g.photoRiders[i]
                drawParked(look, b.x, b.y, b.yaw, false)
                drawFigure(fig, r.x, r.y, r.yaw, if (i == 0) com.northwoodsadv.ride.render.RiderFigure.Pose.THUMBS else PHOTO_POSES[(i - 1) % PHOTO_POSES.size])
                continue
            }
            val t = ((viewTime - 0.3f - 0.45f * i) / PARK_TIME).coerceIn(0f, 1f).toDouble()
            val e = t * t * (3 - 2 * t)
            val a = g.startBikes[i]; val b = g.parkBikes[i]
            if (t < 1) {
                // Rolling in, rider aboard.
                val yaw = com.northwoodsadv.ride.group.Gathering.lerpAngle(a.yaw, b.yaw, kotlin.math.min(1.0, e * 1.3))
                drawParked(look, a.x + (b.x - a.x) * e, a.y + (b.y - a.y) * e, yaw, true)
            } else {
                drawParked(look, b.x, b.y, b.yaw, false)
                val r = g.parkRiders[i]
                drawFigure(fig, r.x, r.y, r.yaw, com.northwoodsadv.ride.render.RiderFigure.Pose.STAND)
            }
        }
    }

    private fun drawParked(look: BikeRenderer, x: Double, y: Double, yaw: Double, ridden: Boolean) {
        val gnd = world.ground
        val cy = kotlin.math.cos(yaw); val sy = kotlin.math.sin(yaw)
        val pitch = kotlin.math.atan((gnd.height(x + cy * 0.7, y + sy * 0.7) - gnd.height(x - cy * 0.7, y - sy * 0.7)) / 1.4)
        gatherM.idt().translate((x - originE).toFloat(), (gnd.height(x, y) - baseH).toFloat(), (-(y - originN)).toFloat())
            .rotateRad(0f, 1f, 0f, yaw.toFloat()).rotateRad(0f, 0f, 1f, pitch.toFloat())
        // On the side stand: leaning a little to the left, bars turned left.
        if (!ridden) gatherM.rotateRad(1f, 0f, 0f, -STAND_LEAN)
        look.renderPose(shader, gatherM, if (ridden) BikeRenderer.Pose.SEATED else BikeRenderer.Pose.NO_RIDER, if (ridden) 0f else STAND_STEER)
    }

    private fun drawFigure(fig: com.northwoodsadv.ride.render.RiderFigure, x: Double, y: Double, yaw: Double, pose: com.northwoodsadv.ride.render.RiderFigure.Pose) {
        fig.render(shader, (x - originE).toFloat(), (world.ground.height(x, y) - baseH).toFloat(), (-(y - originN)).toFloat(), yaw.toFloat(), pose)
    }

    /**
     * The camera off the bike: standing beside it turning slowly round to take it all in, or
     * (tap) a wide shot from up behind, the bike and the view beyond. Eased between the two.
     */
    private fun viewCamera(dt: Float) {
        viewTime += dt
        val g = world.ground
        val tx: Double; val ty: Double; val th: Double; val lookYaw: Double; val pitch: Double; val fov: Float
        val gat = gathering
        if (photo && gat != null) {
            // The photographer, the group lined up in front of the sight.
            val c = gat.camera
            tx = c[0]; ty = c[1]; th = g.height(tx, ty, false) + c[2]
            lookYaw = c[3]; pitch = c[4]; fov = c[5].toFloat()
        } else if (!viewWide) {
            // A slow turn, a full circle in about a minute, from the direction of the view.
            lookYaw = viewYaw + if (holdPan) 0.0 else viewTime * (2 * Math.PI / 60)
            val spot = viewSpotNow
            if (spot != null && (spot.kind == "Scenic view" || spot.kind == "Summit") && kotlin.math.hypot(spot.x - bike.x, spot.y - bike.y) < 90) {
                // Up at the brink, where the view opens out (out past the fire tower on a summit).
                val out = if (spot.kind == "Summit") 14.0 else -1.5
                tx = spot.x + kotlin.math.cos(viewYaw) * out; ty = spot.y + kotlin.math.sin(viewYaw) * out
            } else if (spot != null && spot.kind == "Waterfall" && kotlin.math.hypot(spot.x - bike.x, spot.y - bike.y) > 30) {
                // Walk up the glade towards the falls.
                val toward = kotlin.math.atan2(spot.y - bike.y, spot.x - bike.x)
                val d = kotlin.math.hypot(spot.x - bike.x, spot.y - bike.y) - 24
                tx = bike.x + kotlin.math.cos(toward) * d; ty = bike.y + kotlin.math.sin(toward) * d
            } else {
                // Beside the bike on the side you're looking, so it isn't in the way.
                val left = kotlin.math.cos(viewYaw - bike.yaw - Math.PI / 2) > 0
                val side = bike.yaw + if (left) Math.PI / 2 else -Math.PI / 2
                tx = bike.x + kotlin.math.cos(side) * 1.6; ty = bike.y + kotlin.math.sin(side) * 1.6
            }
            th = g.height(tx, ty, false) + 1.7
            pitch = -0.05; fov = 60f
        } else {
            // Up behind the bikes, looking past them at the sight (the place picked clear of trees).
            if (gat != null) { tx = wideAt[0]; ty = wideAt[1] }
            else {
                val at = world.route.project(bike.x, bike.y)[0]
                world.route.pointAt((at - 30).coerceAtLeast(0.0), viewPt)
                tx = viewPt[0]; ty = viewPt[1]
            }
            val gb = g.height(bike.x, bike.y, false)
            th = maxOf(g.height(tx, ty, false), gb) + if (gat != null && wideHigh) 26.0 else 8.5
            // Aimed a little past the bikes towards the sight, so both are in the picture.
            val fx = gat?.focusX ?: bike.x; val fy = gat?.focusY ?: bike.y
            val fd = kotlin.math.hypot(fx - bike.x, fy - bike.y).coerceAtLeast(1e-6)
            val reach = minOf(fd, 30.0) / fd
            lookYaw = kotlin.math.atan2(bike.y + (fy - bike.y) * reach - ty, bike.x + (fx - bike.x) * reach - tx)
            // Down enough to have the bikes in the lower part of the frame, the sight beyond.
            pitch = -kotlin.math.atan2(th - gb - 1.0, kotlin.math.hypot(bike.x - tx, bike.y - ty) + 30.0); fov = 75f
        }
        val k = if (viewSnap) 1f else 1 - kotlin.math.exp(-dt * 2.5f)
        viewSnap = false
        headPos.set((tx - originE).toFloat(), (th - baseH).toFloat(), (-(ty - originN)).toFloat())
        headDir.set(kotlin.math.cos(lookYaw).toFloat(), kotlin.math.tan(pitch).toFloat(), (-kotlin.math.sin(lookYaw)).toFloat()).nor()
        viewPos.lerp(headPos, k); viewDir.lerp(headDir, k).nor()
        viewFov += (fov - viewFov) * k
        cam.position.set(viewPos); cam.direction.set(viewDir); cam.up.set(0f, 1f, 0f)
        cam.fieldOfView = viewFov; cam.near = 0.25f; cam.far = 6000f
        cam.update()
    }

    /** Just a small Exit in the corner (it fades after a few seconds; a tap brings it back) and the name. */
    private fun drawViewHud(dt: Float) {
        val ui = game.ui
        val u = ui.u
        ui.begin()
        exitTimer -= dt
        val bw = u * 7f; val bh = u * 3.6f
        val bx = ui.w - bw - u * 1.5f; val by = ui.h - bh - u * 1.5f
        // The photo button, along the bottom.
        val pw = u * 20f; val ph = u * 4.4f
        val px = (ui.w - pw) / 2; val py = u * 2.5f
        val canPhoto = gathering != null && photoSwitch < 0
        if (exitTimer > 0) {
            if (ui.button("Exit", bx, by, bw, bh)) { endView(); return }
            val a = (exitTimer / 0.6f).coerceIn(0f, 1f)
            if (!photo) viewSpotNow?.let { ui.text("${it.kind.uppercase()}  ${it.name}", u * 2f, u * 3f, Color(1f, 1f, 1f, 0.9f * a), Align.left, ui.font, ui.w * 0.7f) }
            if (canPhoto) {
                val label = if (photo) "Back to the view" else if (gatherRiders.isEmpty()) "Photo" else "Group photo"
                if (ui.button(label, px, py, pw, ph)) { photoSwitch = 0f; exitTimer = EXIT_SHOWN }
            }
        }
        // Through black to the line-up (or back), then the camera's flash.
        if (photoSwitch >= 0) {
            val was = photoSwitch
            photoSwitch += dt
            if (was < PHOTO_FADE && photoSwitch >= PHOTO_FADE) { photo = !photo; photoTime = 0f; viewSnap = true }
            val a = if (photoSwitch < PHOTO_FADE) photoSwitch / PHOTO_FADE else 1f - (photoSwitch - PHOTO_FADE) / PHOTO_FADE
            ui.rect(0f, 0f, ui.w, ui.h, Color(0f, 0f, 0f, a.coerceIn(0f, 1f)))
            if (photoSwitch >= PHOTO_FADE * 2) photoSwitch = -1f
        }
        if (photo) {
            photoTime += dt
            val f = 1f - (photoTime - 1.6f) / 0.35f
            if (photoTime > 1.6f && f > 0) ui.rect(0f, 0f, ui.w, ui.h, Color(1f, 1f, 1f, f * 0.85f))
        }
        // A tap anywhere else swaps the turning view and the wide one (not in the photo), and shows the buttons again.
        val onButton = exitTimer > 0 && (ui.clicked(bx, by, bw, bh) || (canPhoto && ui.clicked(px, py, pw, ph)))
        if (ui.tapped() && !onButton) { if (!photo) viewWide = !viewWide; exitTimer = EXIT_SHOWN }
    }

    private fun drawPause() {
        val ui = game.ui
        val u = ui.u
        ui.rect(0f, 0f, ui.w, ui.h, Color(0f, 0f, 0f, 0.55f))
        val bw = u * 22f; val bh = u * 5f; val x = (ui.w - bw) / 2
        var y = ui.h * 0.66f
        ui.text("Paused", 0f, y + u * 6, Color.WHITE, Align.center, ui.big, ui.w)
        if (ui.button("Resume", x, y, bw, bh)) paused = false
        y -= bh + u
        // Same as after a fall: back on the route a little behind where you are.
        if (ui.button("Reset position", x, y, bw, bh)) { respawn(); paused = false }
        y -= bh + u
        if (ui.button("Back to start of route", x, y, bw, bh)) {
            bike.reset(world.spawnX, world.spawnY, world.spawnHeading); tracker.resumeAt(0.0); chase.snap(); paused = false
            fuel?.let { it.litres = it.capacity }
            safeX = world.spawnX; safeY = world.spawnY; safeHeading = world.spawnHeading
            clearRideSave()
            group?.placeAround(0.0)
        }
        y -= bh + u
        group?.let { g ->
            // Change places: the group pulls up and re-forms around you.
            val label = "Place: " + RideSetupScreen.placeName(g.playerSlot, g.riders.size)
            if (ui.button(label, x, y, bw, bh)) {
                val p = world.route.pointAt(tracker.along); val q = world.route.pointAt(tracker.along + 6)
                if (world.ground.scenery.solidAt(p[0], p[1], 1.5) == null) bike.reset(p[0], p[1], kotlin.math.atan2(q[1] - p[1], q[0] - p[0]))
                chase.snap()
                g.moveTo((g.playerSlot + 1) % g.size, tracker.along)
                settings.groupSlot = g.playerSlot; settings.save()
            }
            y -= bh + u
        }
        fuel?.let { f ->
            if (f.onReserve && ui.button("Call a clubmate for fuel", x, y, bw, bh)) { callForFuel(f); paused = false }
            if (f.onReserve) y -= bh + u
        }
        if (ui.button("Main menu", x, y, bw, bh)) game.toMenu()
        y -= bh + u * 2
        ui.text("Keys: W/S throttle/front brake, A/D lean, Space rear brake (hold at a stop to reverse), F stand, Q/E gears, C camera, M map, P auto-ride, Backspace reset",
            u * 4, y, Color.LIGHT_GRAY, Align.center, ui.font, ui.w - u * 8, true)
    }

    override fun pause() { achievements.save(); saveRide() }

    override fun dispose() {
        achievements.save()
        saveRide()
        chunks.dispose(); shader.dispose(); bikeRenderer.dispose(); audio.dispose()
        groupLooks.forEach { it.dispose() }
        figures.forEach { it.dispose() }
        skyShader.dispose(); skyQuad.dispose(); wake.dispose(); fallsFx.dispose()
        navTex?.dispose(); navBatch.dispose()
    }

    private object Ui2 { val AUTO = Color(0.6f, 0.9f, 1f, 1f); val GROUP = Color(1f, 0.8f, 0.45f, 1f) }

    private companion object {
        /** Within this (m) of the pumps you can fill up. */
        const val FILL_REACH = 7.0
        /** Litres a second from the pump (a real one gives about 8 a minute; this is quicker to wait for). */
        const val FILL_RATE = 1.2
        /** A clubmate's can: litres, and the wait for them to ride out with it (hours). */
        const val CAN_LITRES = 3.785411784
        const val CAN_WAIT_HOURS = 40.0 / 60.0
        /** Seconds Exit stays up after a tap. */
        const val EXIT_SHOWN = 4f
        /** Seconds for a bike to roll in and park. */
        const val PARK_TIME = 3.2f
        const val PHOTO_FADE = 0.35f
        /** Side stand: lean (radians, to the left) and bars turned. */
        const val STAND_LEAN = 0.16f
        const val STAND_STEER = 0.35f
        /** Up behind the bike for the wide shot (m). */
        const val WIDE_BACK = 19.0
        /** Helmets: the player's, then the group's riders'. */
        val HELMETS = intArrayOf(0xf0f0f0, 0xb8322a, 0x1c1c1c, 0x2c5aa0, 0xe08a1e)
        val PHOTO_POSES = listOf(com.northwoodsadv.ride.render.RiderFigure.Pose.WAVE, com.northwoodsadv.ride.render.RiderFigure.Pose.STAND,
            com.northwoodsadv.ride.render.RiderFigure.Pose.WAVE, com.northwoodsadv.ride.render.RiderFigure.Pose.THUMBS)
        val GOLD = Color(0.95f, 0.72f, 0.2f, 1f)
        val HERO = Color(1f, 0.55f, 0.1f, 1f)
        val FAIL = Color(0.9f, 0.35f, 0.3f, 1f)
    }
}
