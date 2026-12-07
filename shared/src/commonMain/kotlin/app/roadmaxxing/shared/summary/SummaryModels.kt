package app.roadmaxxing.shared.summary

data class GeoPoint(val lat: Double, val lon: Double)

/** [fresh] = first driven in this drive. */
data class CardPolyline(val points: List<GeoPoint>, val fresh: Boolean)

data class DriveCardData(
    val driveId: Long, val startMs: Long, val endMs: Long,
    val distanceM: Double, val durationMs: Long,
    /** null when unknown. Max speed is deliberately not part of the card (drive-safe principle). */
    val avgSpeedMps: Double?,
    val newLengthM: Double,
    /** Simplified, privacy-trimmed (first and last 300 m removed). */
    val route: List<CardPolyline>,
    val regionName: String?,
) {
    /** True when the drive added at least 1 m of new road. */
    val hasNewRoads: Boolean get() = newLengthM >= 1.0

    /**
     * The big number of the card: new road when there is some, else the driven distance. Always the FINAL value;
     * the preview count-up animation ends on exactly this value (1f progress = final, as exported).
     */
    val heroMeters: Double get() = if (hasNewRoads) newLengthM else distanceM
}

data class CityCardData(
    val regionId: Long, val name: String,
    val percent: Double, val percentMajor: Double, val percentLocal: Double,
    val districtsCompleted: Int, val districtsTotal: Int,
    /** New road length in the last 7 days. */
    val weekNewLengthM: Double,
    val boundary: List<List<GeoPoint>>,
    val driven: List<List<GeoPoint>>,
)
