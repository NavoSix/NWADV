package com.northwoodsadv.ride

import com.badlogic.gdx.Game
import com.badlogic.gdx.Gdx
import com.northwoodsadv.ride.gen.RouteParams
import com.northwoodsadv.ride.screens.LoadingScreen
import com.northwoodsadv.ride.screens.MenuScreen
import com.northwoodsadv.ride.ui.Ui

/** Northwoods ADV: ride generated New Hampshire back-road routes, from highway to Class VI. */
open class NwadvGame(val platform: Platform, private val startRoute: RouteParams? = null, val autoplay: Boolean = false) : Game() {
    lateinit var ui: Ui; private set
    lateinit var settings: Settings; private set

    override fun create() {
        settings = Settings()
        ui = Ui()
        Gdx.input.inputProcessor = ui
        ui.resize(Gdx.graphics.width, Gdx.graphics.height)
        // Development: choose the bike / open the garage from the desktop command line.
        System.getProperty("nwadv.bike")?.let { settings.bikeId = it }
        if (System.getProperty("nwadv.unlockAll") != null) com.northwoodsadv.ride.progress.Achievement.entries.forEach { settings.unlock(it) }
        System.getProperty("nwadv.paint")?.let { settings.setPaint(settings.bikeId, it) }
        when {
            System.getProperty("nwadv.garage") != null -> setScreen(com.northwoodsadv.ride.screens.BikeSelectScreen(this))
            System.getProperty("nwadv.generator") != null -> {
                // Development: with a route on the command line, open the generator on its settings.
                if (startRoute != null) settings.generator = startRoute
                setScreen(com.northwoodsadv.ride.screens.GeneratorScreen(this))
            }
            // Development: the ride setup for a route on the command line.
            System.getProperty("nwadv.setup") != null && startRoute != null -> openRoute(startRoute)
            // Development: a route on the command line rides it straight away.
            startRoute != null -> beginRide(startRoute)
            else -> setScreen(MenuScreen(this))
        }
    }

    override fun resize(width: Int, height: Int) {
        ui.resize(width, height)
        super.resize(width, height)
    }

    /** A route was chosen: on to the ride setup (assists and conditions), then the ride. */
    fun openRoute(params: RouteParams, back: () -> Unit = { toMenu() }) = setScreen(com.northwoodsadv.ride.screens.RideSetupScreen(this, params, back))

    /** Rides [params] with the settings as they are. */
    fun beginRide(params: RouteParams) {
        ownRoute = params.preset == null
        routeKey = params.saveKey; routeHash = params.identity
        settings.rememberRoute(params)
        setScreen(LoadingScreen(this, params))
    }

    /** The route being ridden is one the rider generated (achievements on "your own routes" count). */
    var ownRoute = false; private set
    /** The route being ridden, for saving where the rider left off ([RideSave]). */
    var routeKey: String? = null; private set
    var routeHash = 0; private set

    fun toMenu(message: String? = null) = setScreen(MenuScreen(this, message))

    override fun setScreen(screen: com.badlogic.gdx.Screen?) {
        val old = getScreen()
        super.setScreen(screen)
        old?.dispose()
    }

    override fun dispose() {
        getScreen()?.dispose()
        ui.dispose()
    }
}
