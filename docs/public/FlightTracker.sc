/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

// #region setup
//> using scala "3.9.0"
//> using dep "com.yoohaemin::decval-core:0.1.0-M1"

import decval.*
// #endregion setup

// #region types
case class Airport(name: String)
case class Svg(markup: String)
case class RadarImage(pixels: Vector[Int])
case class AirspaceRestriction(zone: String)
// #endregion types

// #region map
trait MapNeeds[F[+_]] {
  def airports: F[Map[String, Airport]]
  def weatherRadar: F[RadarImage]
  def silhouettes: F[Map[String, Svg]]
}
// #endregion map

// #region planner
trait FlightPlannerNeeds[F[+_]] {
  def airports: F[Map[String, Airport]]
  def weatherRadar: F[RadarImage]
  def restrictions: F[Set[AirspaceRestriction]]
}
// #endregion planner

// #region server
trait WebServerNeeds[F[+_]] {
  def serverPort: F[Int]
}
// #endregion server

// #region tracker
trait FlightTracker[F[+_]]
    extends MapNeeds[F]
    with FlightPlannerNeeds[F]
    with WebServerNeeds[F]
// #endregion tracker

// #region aviation
object AviationApi {
  val directory = Map(
    "HND" -> Airport(name = "Haneda"),
    "NRT" -> Airport(name = "Narita")
  )

  val zones = Set(AirspaceRestriction(zone = "Demo A"))
}
// #endregion aviation

// #region other
val weather = RadarImage(pixels = Vector(0, 8, 2, 0))

val artwork = Map(
  "jet" -> Svg(markup = """<svg viewBox="0 0 12 12">
    <path d="M6 0L12 11L6 9L0 11Z"/>
  </svg>""")
)
// #endregion other

// #region native
def supplied[A](
  label: String,
  value: A
): DirectAccess.Loader[A] = {
  val cell = nativeModel.cell[A](label = label)
  val source = cell.source[Resolved](read = Right(value))
  cell.load(source = source)
}
// #endregion native

// #region directory
val apiAirports = supplied(
  label = "Aviation API",
  value = AviationApi.directory
)
// #endregion directory

// #region rest
val readRestrictions = supplied(
  label = "Aviation API",
  value = AviationApi.zones
)

val readRadar = supplied(
  label = "Weather service",
  value = weather
)

val readArt = supplied(
  label = "Bundled assets",
  value = artwork
)
// #endregion rest

// #region env
val environment = flatModel.source[Resolved](
  label = "Environment"
)(
  lookup = keys => Right(sys.env)
)
// #endregion env

// #region port
val portNumber = flatModel.int.emap(
  refine = n => {
    if (n >= 1 && n <= 65535) {
      Right(n)
    } else {
      Left(DecodeError.Invalid(message = "Invalid port"))
    }
  }
)
// #endregion port

// #region fallback
val deploymentPort = environment(key = "SERVER_PORT")
  .load(decoder = portNumber)

val readPort = deploymentPort.orElse(
  next = Loader.constant(label = "Default", value = 8080)
)
// #endregion fallback

// #region blueprint
def trackerPlan(
  directory: DirectAccess.Loader[Map[String, Airport]]
) = {
  val instructions = new FlightTracker[DirectAccess.Loader] {
    def airports = directory
    def weatherRadar = readRadar
    def silhouettes = readArt
    def restrictions = readRestrictions
    def serverPort = readPort
  }

  LoadPlan.of[FlightTracker](blueprint = instructions)
}
// #endregion blueprint

// #region first
val plan = trackerPlan(directory = apiAirports)
val result = plan.directDetailed()
// #endregion first

// #region consumers
def mapSummary(data: MapNeeds[Resolved]): String = {
  val airport = data.airports("HND").name
  val icons = data.silhouettes.size
  val pixels = data.weatherRadar.pixels.size
  s"Map: $airport, $icons icon(s), $pixels radar pixels"
}

def routeSummary(data: FlightPlannerNeeds[Resolved]): String = {
  val count = data.restrictions.size
  s"Planner: $count restricted zone(s)"
}

def serverSummary(data: WebServerNeeds[Resolved]): String =
  s"Server: port ${data.serverPort}"
// #endregion consumers

// #region report
result match {
  case Right(loaded) =>
    val tracker: FlightTracker[Resolved] = loaded.value
    println(mapSummary(data = tracker))
    println(routeSummary(data = tracker))
    println(serverSummary(data = tracker))

  case Left(issues) =>
    println(LoadErrors.fromIssues(issues = issues))
}
// #endregion report

// #region switch
val localCopy = AviationApi.directory
val databaseAirports = supplied(
  label = "Database",
  value = localCopy
)

val revised = trackerPlan(directory = databaseAirports)
val updated = revised.direct()
// #endregion switch

// #region trace
updated.foreach { loaded =>
  val fields = Inspection.safe(loaded = loaded)
  fields.sortBy(_.field).foreach { field =>
    println(s"${field.field} from ${field.source.ref.label}")
  }
}
// #endregion trace
