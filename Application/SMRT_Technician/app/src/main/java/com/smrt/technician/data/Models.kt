package com.smrt.technician.data

import com.smrt.technician.R

/** One tyre position, e.g. code "FL", label "Front Left". */
data class Tyre(val code: String, val label: String)

data class AxleRow(val name: String, val left: List<Tyre>, val right: List<Tyre>)

data class VehicleType(
    val key: String,
    val label: String,
    val iconRes: Int,
    val tyreCount: Int,
    val hasRouteType: Boolean,
    val rows: List<AxleRow>,
) {
    val allTyres: List<Tyre> get() = rows.flatMap { it.left + it.right }
}

/** Same tyre layouts as VEHICLE_CONFIG in the Flask app. */
object VehicleConfig {
    val car = VehicleType(
        "car", "Car", R.drawable.car, 4, false,
        listOf(
            AxleRow("Front", listOf(Tyre("FL", "Front Left")), listOf(Tyre("FR", "Front Right"))),
            AxleRow("Back", listOf(Tyre("BL", "Back Left")), listOf(Tyre("BR", "Back Right"))),
        ),
    )
    val bus = VehicleType(
        "bus", "Bus", R.drawable.bus, 6, true,
        listOf(
            AxleRow("Front", listOf(Tyre("FL", "Front Left")), listOf(Tyre("FR", "Front Right"))),
            AxleRow(
                "Back",
                listOf(Tyre("BL1", "Back Left 1"), Tyre("BL2", "Back Left 2")),
                listOf(Tyre("BR1", "Back Right 1"), Tyre("BR2", "Back Right 2")),
            ),
        ),
    )
    val doubleDecker = VehicleType(
        "doubledecker", "Double Decker Bus", R.drawable.double_decker_bus, 10, true,
        listOf(
            AxleRow("Front", listOf(Tyre("FL", "Front Left")), listOf(Tyre("FR", "Front Right"))),
            AxleRow(
                "Middle",
                listOf(Tyre("ML1", "Middle Left 1"), Tyre("ML2", "Middle Left 2")),
                listOf(Tyre("MR1", "Middle Right 1"), Tyre("MR2", "Middle Right 2")),
            ),
            AxleRow(
                "Back",
                listOf(Tyre("BL1", "Back Left 1"), Tyre("BL2", "Back Left 2")),
                listOf(Tyre("BR1", "Back Right 1"), Tyre("BR2", "Back Right 2")),
            ),
        ),
    )
    val all = listOf(car, bus, doubleDecker)
    fun byKey(key: String): VehicleType? = all.firstOrNull { it.key == key }
}

/** The physical ESP32 gauges (ESP_DEVICES in app.py). */
data class EspDevice(val id: String, val label: String)

val ESP_DEVICES = listOf(
    EspDevice("ESP_001", "Device 1"),
    EspDevice("ESP_002", "Device 2"),
    EspDevice("ESP_003", "Device 3"),
)

fun deviceLabel(id: String): String = ESP_DEVICES.firstOrNull { it.id == id }?.label ?: ""

data class User(val username: String, val role: String, val name: String)

/** A row of the `vehicles` table. */
data class VehicleRow(
    val id: String,
    val vehicleType: String,
    val plateImageKey: String,
    val plateText: String,
    val odometerImageKey: String,
    val odometerText: String,
    val tyresJson: String,
    val routeType: String,
    val addedBy: String,
    val addedByUsername: String,
    val lastEdited: String,
    val tyreReadingsJson: String,
)
