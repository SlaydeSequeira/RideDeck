package com.example.myapplication.modules

/** Which of the phone's cameras a camera tile shows. */
enum class CameraLens { BACK, FRONT }

/**
 * Every tile a rider can put on a dashboard. Sizes are in grid cells, each
 * roughly 65 dp square: a portrait layout is 6 cells wide and 12 tall, a
 * landscape one 12 wide and 6 tall.
 *
 * The names are saved in layouts, so never rename an entry; add new ones instead.
 */
enum class ModuleKind(
    val title: String,
    val blurb: String,
    val defaultCols: Int,
    val defaultRows: Int,
    val minCols: Int,
    val minRows: Int,
) {
    MAP("Map", "Live map with your position and route", 6, 6, 3, 3),
    PLAYER("Music", "Spotify controls and your playlists", 6, 3, 3, 2),
    NAVIGATION("Navigation", "Turn-by-turn directions with voice", 6, 2, 3, 2),
    SPEEDOMETER("Speedometer", "Your speed from GPS", 3, 2, 2, 1),
    SESSION("Ride tracker", "Time, distance, average and top speed", 3, 3, 3, 2),
    CAMERA_BACK("Back camera", "Live view from the main camera", 3, 3, 2, 2),
    CAMERA_FRONT("Front camera", "Live view from the selfie camera", 3, 3, 2, 2),
    CLOCK("Clock", "Time, date and phone battery", 3, 1, 2, 1),
    COMPASS("Compass", "The direction you are heading", 2, 2, 2, 1),
    WEATHER("Weather", "Temperature, rain and wind where you are", 3, 2, 2, 1),
    ALTITUDE("Altitude", "Height above sea level and climb", 3, 1, 2, 1),
    LEAN("Lean angle", "Estimated lean in corners", 3, 2, 2, 2),
    CONTROLS("Quick controls", "Brightness, helmet audio, volume and a rain lock", 3, 2, 2, 1),
    GEAR("Gear advice", "The gear that suits your speed, the slope and the load", 3, 2, 2, 1),
    DAYLIGHT("Daylight", "Time to sunset and dark, and low sun warnings", 3, 2, 2, 1),
    WIND("Wind", "Side wind and gusts on the way you're heading", 3, 2, 2, 1),
    FUEL("Fuel range", "How far your tank still goes, and fuel nearby", 3, 2, 2, 1),
}
