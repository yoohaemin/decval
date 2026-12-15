/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval.examples

import java.net.URI
import java.nio.file.Files

import munit.FunSuite
import zio.{ Duration, UIO, ZIO }

import decval.*

final class TwelveFactorSuite extends FunSuite {

  import TwelveFactor.*

  test("environment wins, the file fills in, the password is redacted") {
    val loaded = load(Map("SERVER_PORT" -> "9090", "TIMEOUTS_REQUEST" -> "10 seconds")).toOption.get
    val config = loaded.value
    assertEquals(config.port.value, 9090)
    assertEquals(config.databaseUrl, new URI("postgres://db.internal:5432/app"))
    assertEquals(config.requestTimeout, Duration.fromSeconds(10))
    assertEquals(config.shutdownTimeout, Duration.fromSeconds(45))
    val report = Support.report(loaded)
    assert(report.contains("port = 9090  (from env)"), report)
    assert(report.contains("databasePassword = <redacted>  (from application.conf)"), report)
    assert(
      report.exists(_.startsWith("requestTimeout = \"10 seconds\"  (from env)")),
      report
    )
    assert(!report.mkString.contains("from-file"))
    assert(
      Support
        .report(loaded, Set("databasePassword"))
        .contains("databasePassword = \"from-file\"  (from application.conf)")
    )
  }

  test("every invalid field is reported at once and nothing falls through to the file") {
    val result = load(Map("SERVER_PORT" -> "70000", "DATABASE_URL" -> "not a uri"))
    result match {
      case Left(problems: Vector[?]) =>
        assertEquals(problems.size, 2)
        assert(
          problems.exists {
            case FieldLoadError.Decode(SourceKey(_, "SERVER_PORT"), DecodeError.Invalid(message)) =>
              message == "port must be between 1 and 65535"
            case _ => false
          },
          problems
        )
        assert(
          problems.exists {
            case FieldLoadError
                  .Decode(SourceKey(_, "DATABASE_URL"), DecodeError.Invalid(message)) =>
              message.contains("URI")
            case _ => false
          },
          problems
        )
      case other => fail(s"unexpected $other")
    }
  }

  test("cross-field validation rejects a shutdown timeout shorter than the request timeout") {
    assertEquals(
      load(Map("TIMEOUTS_SHUTDOWN" -> "5 seconds")),
      Left(Vector(Inconsistent("shutdown timeout PT5S is shorter than request timeout PT30S")))
    )
  }

  test("an unreadable configuration file is a startup failure, not a fallback") {
    assert(load(Map.empty, "server { port = ").isLeft)
  }

}

final class FeatureFlagsSuite extends FunSuite {

  import FeatureFlags.*
  import decval.ZIOAccess.given

  test("refreshes a shared snapshot and keeps the last good flags through a malformed edit") {
    val path = Files.createTempFile("flags", ".json")
    Files.writeString(path, initial)
    val (first, during, second) = Support.unsafeRun(
      jsonFile(path, Duration.fromSeconds(5)).flatMap { cache =>
        views(cache.source).environment.flatMap { environment =>
          val all = environment.get[View[UIO, Flags[Resolved]]]
          for {
            first <- all.load
            _     <- ZIO.succeed(
              Files.writeString(
                path,
                """{ "ui": { "darkMode": true }, "rollout": { "percent": 50"""
              )
            )
            _      <- cache.refresh
            during <- all.load
            _      <- ZIO.succeed(
              Files.writeString(
                path,
                """{ "ui": { "darkMode": true }, "rollout": { "percent": 50, "allowList": [] } }"""
              )
            )
            _      <- cache.refresh
            second <- environment.get[View[UIO, DarkMode[Resolved]]].load
          } yield (first, during, second)
        }
      }
    )
    assertEquals(
      (first.darkMode, first.rolloutPercent, first.allowList),
      (false, 10, Vector("alice", "bob"))
    )
    assertEquals((during.darkMode, during.rolloutPercent), (false, 10))
    assertEquals(second.darkMode, true)
  }

  test("the narrowed view declares only its own key") {
    val source = jsoniterJsonModel.documentSource[UIO]("flags")(ZIO.succeed(Right(initial)))
    assertEquals(
      LoadPlan.of[DarkMode](new Blueprint(source)).dependencies.map(_.key),
      Vector("ui.darkMode")
    )
  }

  test("the startup check fails with every field error, then with the rollout's range") {
    val path = Files.createTempFile("flags", ".json")
    Files.writeString(path, "[]")
    val startup =
      jsonFile(path, Duration.fromSeconds(5)).flatMap(cache => views(cache.source).environment.flip)
    val missing = Support.unsafeRun(startup).errors
    Files.writeString(path, initial.replace("10", "150"))
    val outOfRange = Support.unsafeRun(startup).errors
    assertEquals(missing.size, 3)
    assertEquals(outOfRange, Vector("rollout 150% is outside 0..100"))
  }

}

final class OperatorOverridesSuite extends FunSuite {

  import OperatorOverrides.*

  test(
    "overrides apply on the next read, writes are validated, history and projections redact"
  ) {
    val transcript = Support.unsafeRun(open().flatMap {
      case Left(problem)  => ZIO.succeed(Vector(s"failed: $problem"))
      case Right(console) =>
        for {
          before  <- console.show
          applied <- console.set("maintenance", ops.BooleanValue(true), ExpectedRevision.Absent)
          after   <- console.show
          stale   <- console.set("maintenance", ops.BooleanValue(false), ExpectedRevision.Exact(99))
          wrongType <- console.set(
            "maxConnections",
            ops.StringValue("many"),
            ExpectedRevision.Absent
          )
          readOnly <- console.set("apiKey", ops.StringValue("sk-other"), ExpectedRevision.Absent)
          bumped   <- console.set("maxConnections", ops.NumberValue(200), ExpectedRevision.Absent)
          view     <- console.overridesView()
          trail    <- console.history("maintenance")
          removed  <- console.remove("maintenance", 1L)
          restored <- console.show
        } yield before ++ Vector(applied) ++ after ++ Vector(
          stale,
          wrongType,
          readOnly,
          bumped
        ) ++ view ++ trail ++ Vector(removed) ++ restored
    })
    val text = transcript.mkString("\n")
    assert(transcript.contains("maintenance = false  (from application.conf)"), text)
    assert(transcript.contains("set maintenance -> revision 1"), text)
    assert(transcript.contains("maintenance = true  (from overrides)"), text)
    assert(
      transcript.exists(
        _.startsWith(
          "set maintenance rejected: Storage(Conflict(features.maintenance,Exact(99),Some(1)))"
        )
      ),
      text
    )
    assert(
      transcript.exists(line =>
        line.startsWith(
          "set maxConnections rejected: InvalidValue(maxConnections,Expected(number,string))"
        )
      ),
      text
    )
    assert(transcript.contains("set apiKey rejected: NotWritable(apiKey)"), text)
    assert(transcript.contains("set maxConnections -> revision 2"), text)
    assert(transcript.contains("maintenance: true rev=Some(1)"), text)
    assert(transcript.contains("apiKey: <unavailable> rev=None"), text)
    assert(transcript.contains("r1 true by operator@example"), text)
    assert(transcript.contains("removed override for maintenance"), text)
    assert(restoredShows(transcript), text)
    assert(!text.contains("sentinel"), text)
  }

  private def restoredShows(transcript: Vector[String]): Boolean =
    transcript.lastIndexOf(
      "maintenance = false  (from application.conf)"
    ) > transcript.indexOf("removed override for maintenance") &&
      transcript.last == "apiKey = <redacted>  (from application.conf)"

}

final class ParameterStoreSuite extends FunSuite {

  import ParameterStore.*

  test(
    "fourteen fields over thirteen distinct keys cost two paged calls, " +
      "and duplicates are fetched once"
  ) {
    val (loaded, calls) = Support.unsafeRun(load())
    val config          = loaded.toOption.get.value
    assertEquals(
      (config.db.host, config.db.port, config.replicaHost, config.metricsEnabled),
      ("db.internal", 5432, "db.internal", true)
    )
    assertEquals(calls.size, 2)
    assertEquals(calls.map(_.size), Vector(10, 3))
    assertEquals(calls.flatten.sorted, values.keys.toVector.sorted)
  }

  test("a missing parameter is reported by key") {
    val (loaded, _) = Support.unsafeRun(load(values - "/app/stage"))
    assertEquals(loaded, Left(Vector(Missing("stage"))))
  }

}

final class KubernetesDeploymentSuite extends FunSuite {

  import KubernetesDeployment.*

  test("ConfigMap files override defaults and the secret is never recorded") {
    val directory = Files.createTempDirectory("configmap")
    Files.writeString(directory.resolve("app.replicas"), "5\n")
    Files.writeString(directory.resolve("app.tracing"), "true")
    val plan   = wire(directory, Map("DATABASE_PASSWORD" -> "sentinel-secret")).toOption.get
    val loaded = plan.direct().toOption.get
    assertEquals(
      (
        loaded.value.replicas,
        loaded.value.logLevel,
        loaded.value.tracing,
        loaded.value.databasePassword
      ),
      (5, "info", true, "sentinel-secret")
    )
    val report = Support.report(loaded, Set("databasePassword"))
    assert(report.contains("replicas = 5  (from configmap)"), report)
    assert(report.contains("logLevel = \"info\"  (from defaults.conf)"), report)
    assert(report.contains("databasePassword = <unavailable>  (from secret)"), report)
    assert(!loaded.toString.contains("sentinel-secret"))
  }

  test("a malformed ConfigMap file fails loudly instead of falling back to the default") {
    val directory = Files.createTempDirectory("configmap")
    Files.writeString(directory.resolve("app.replicas"), "many")
    val plan = wire(directory, Map("DATABASE_PASSWORD" -> "x")).toOption.get
    assertEquals(
      plan.direct(),
      Left(
        Vector(
          FieldLoadError.Decode(
            SourceKey(plan.dependencies.head.source, "app.replicas"),
            DecodeError.Invalid("text is not a valid number")
          )
        )
      )
    )
  }

}
