package com.northwoodsadv.ride.desktop

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3Application
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3ApplicationConfiguration
import com.badlogic.gdx.graphics.Pixmap
import com.badlogic.gdx.graphics.PixmapIO
import com.badlogic.gdx.utils.ScreenUtils
import com.northwoodsadv.ride.NwadvGame
import com.northwoodsadv.ride.Platform
import com.northwoodsadv.ride.gen.RouteParams

class DesktopPlatform(touch: Boolean = false) : Platform {
    override val isTouchDevice = touch
}

/**
 * Usage: desktop [--auto] [--size 1600x900] [--shots out-dir --shot-times 5,10,20]
 * Starts at the menu, or rides a route straight away with --sampler (the Northwoods Sampler) or
 * --seed <n> (a generated route; set its sliders with --miles, --pavement, --classvi, --hills,
 * --twists, --water, --heroes, --villages, 0..1 except miles; --loop to come back round to the start).
 * The screenshot options are for automated visual checks. Development extras: --no-hud,
 * --start-at <route m>, --start-road-at [<road>:]<m>, --dev-streams <route m,...>,
 * --bike <id>, --paint <id>, --unlock-all, --garage, --garage-paints-open, --generator, --dump-scenery,
 * --group <riders>[:<your place>], --view pan|wide|front|photo (straight into Enjoy the view, or its group photo), --start-turn <degrees>, --clean-hud (no route title or load notes), --hour <time of day>.
 */
fun main(args: Array<String>) {
    var route: RouteParams? = null
    fun gen(f: (RouteParams) -> RouteParams) { route = f(route ?: RouteParams(RouteParams.randomSeed())) }
    var auto = false
    var w = 1280; var h = 720
    var shotsDir: String? = null
    var shotTimes = listOf<Float>()
    var camera: String? = null
    var touch = false
    var gpsCollapsed: Boolean? = null
    var group: List<Int>? = null
    var adventure: Boolean? = null
    var i = 0
    while (i < args.size) {
        when (args[i]) {
            "--auto" -> auto = true
            "--size" -> { val p = args[++i].split("x"); w = p[0].toInt(); h = p[1].toInt() }
            "--shots" -> shotsDir = args[++i]
            "--shot-times" -> shotTimes = args[++i].split(",").map { it.toFloat() }
            "--camera" -> camera = args[++i]
            "--touch" -> touch = true
            "--gps-collapsed" -> gpsCollapsed = true
            "--view" -> System.setProperty("nwadv.view", args[++i])
            "--group" -> group = args[++i].split(":").map { it.toInt() }
            "--start-at" -> System.setProperty("nwadv.startAt", args[++i])
            "--start-road-at" -> System.setProperty("nwadv.startRoadAt", args[++i])
            "--no-hud" -> System.setProperty("nwadv.noHud", "1")
            "--hour" -> System.setProperty("nwadv.hour", args[++i])
            "--clean-hud" -> System.setProperty("nwadv.cleanHud", "1")
            "--dev-streams" -> System.setProperty("nwadv.devStreams", args[++i])
            "--adventure" -> adventure = true
            "--setup" -> System.setProperty("nwadv.setup", "1")
            "--fuel" -> System.setProperty("nwadv.fuel", args[++i])
            "--bike" -> System.setProperty("nwadv.bike", args[++i])
            "--paint" -> System.setProperty("nwadv.paint", args[++i])
            "--unlock-all" -> System.setProperty("nwadv.unlockAll", "1")
            "--garage" -> System.setProperty("nwadv.garage", "1")
            "--generator" -> System.setProperty("nwadv.generator", "1")
            "--start-turn" -> System.setProperty("nwadv.startTurn", args[++i])
            "--dump-scenery" -> System.setProperty("nwadv.dumpScenery", "1")
            "--sampler" -> route = RouteParams.SAMPLER
            "--seed" -> { val n = args[++i].toLong(); gen { it.copy(seed = n, preset = null) } }
            "--miles" -> { val v = args[++i].toDouble(); gen { it.copy(miles = v) } }
            "--pavement" -> { val v = args[++i].toDouble(); gen { it.copy(pavement = v) } }
            "--classvi" -> { val v = args[++i].toDouble(); gen { it.copy(classVI = v) } }
            "--hills" -> { val v = args[++i].toDouble(); gen { it.copy(hills = v) } }
            "--twists" -> { val v = args[++i].toDouble(); gen { it.copy(twists = v) } }
            "--water" -> { val v = args[++i].toDouble(); gen { it.copy(water = v) } }
            "--heroes" -> { val v = args[++i].toDouble(); gen { it.copy(heroes = v) } }
            "--villages" -> { val v = args[++i].toDouble(); gen { it.copy(villages = v) } }
            "--loop" -> gen { it.copy(loop = true) }
            "--garage-angle" -> System.setProperty("nwadv.garageAngle", args[++i])
            "--garage-cam" -> System.setProperty("nwadv.garageCam", args[++i])
            "--garage-paints-open" -> System.setProperty("nwadv.garagePaintsOpen", "1")
            else -> System.err.println("Unknown option ${args[i]}")
        }
        i++
    }
    val config = Lwjgl3ApplicationConfiguration().apply {
        setTitle("Northwoods ADV")
        setWindowedMode(w, h)
        useVsync(true)
        setForegroundFPS(60)
        setBackBufferConfig(8, 8, 8, 8, 24, 0, 4)
    }
    val game = object : NwadvGame(DesktopPlatform(touch), route, auto) {
        private var t = 0f
        private var shot = 0
        override fun create() {
            super.create()
            camera?.let { settings.camera = com.northwoodsadv.ride.render.CameraMode.valueOf(it) }
            gpsCollapsed?.let { settings.gpsCollapsed = it }
            adventure?.let { settings.adventure = it }
            group?.let { settings.groupRiders = it[0]; settings.groupSlot = it.getOrElse(1) { 0 } }
        }
        override fun render() {
            super.render()
            val dir = shotsDir ?: return
            t += Gdx.graphics.deltaTime
            if (shot < shotTimes.size && t >= shotTimes[shot]) {
                val pm: Pixmap = Pixmap.createFromFrameBuffer(0, 0, Gdx.graphics.backBufferWidth, Gdx.graphics.backBufferHeight)
                val flipped = Pixmap(pm.width, pm.height, pm.format)
                for (y in 0 until pm.height) flipped.drawPixmap(pm, 0, y, pm.width, 1, 0, pm.height - 1 - y, pm.width, 1)
                PixmapIO.writePNG(Gdx.files.absolute("$dir/shot_${shot}.png"), flipped)
                pm.dispose(); flipped.dispose()
                println("screenshot ${shot} at t=$t")
                shot++
                if (shot == shotTimes.size) Gdx.app.exit()
            }
            @Suppress("unused") val keep = ScreenUtils::class
        }
    }
    Lwjgl3Application(game, config)
}
