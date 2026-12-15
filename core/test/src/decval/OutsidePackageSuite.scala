/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package outside

import scala.collection.immutable.VectorMap

import munit.FunSuite

import decval.*
import decval.TestModel.*

trait Endpoint[F[+_]] { def host: F[String]; def `port+`: F[Int] }

trait Service[F[+_]] { def name: F[String]; def endpoint: Endpoint[F] }

/**
 * Application code lives outside `decval`: it builds plans only through `LoadPlan.of`.
 */
final class OutsidePackageSuite extends FunSuite {

  test("model instances have stable decoder types and stay distinct from customized models") {
    val text: flatModel.type       = decval.flatModel
    val tree: jsonModel.type       = decval.jsonModel
    val textInt: text.Decoder[Int] = flatModel.int
    val treeInt: tree.Decoder[Int] = jsonModel.int
    assert(textInt eq text.int)
    assert(treeInt eq tree.int)
    val invalid = compileErrors("""
      object custom extends JsonModel with Bytes
      val wrong: custom.Decoder[Int] = jsonModel.int
    """)
    assert(invalid.contains("custom.Decoder"), invalid)
  }

  test("custom query runners inherit their effect and query projections") {
    val runner = new QueryRunner[Option, Resolved] {
      def run[A](query: A): Option[A]           = Some(query)
      def pure[A](value: A): A                  = value
      def map[A, B](value: A)(f: A => B): B     = f(value)
      def flatMap[A, B](value: A)(f: A => B): B = f(value)
    }
    val query: runner.Query[Int]   = 42
    val effect: runner.Effect[Int] = runner.run(query)
    assertEquals(effect, Some(42))
  }

  test("LoadPlan.of expands outside the library, which cannot reach the erased plan boundary") {
    val values: Map[String, Value] = Map(
      "name"           -> StringValue("api"),
      "endpoint.host"  -> StringValue("api.internal"),
      "endpoint.port+" -> NumberValue(8080)
    )
    val env = source[Resolved]("env")(keys =>
      Right(keys.flatMap(key => values.get(key).map(key -> SourceValue(_))).toMap)
    )
    val plan = LoadPlan.of[Service](new Service[Load[Resolved, FieldLoadError]] {
      def name     = env("name").load(string)
      def endpoint = new Endpoint[Load[Resolved, FieldLoadError]] {
        def host    = env("endpoint.host").load(string)
        def `port+` = env("endpoint.port+").load(int)
      }
    })
    val service = plan.direct().toOption.get.value
    assertEquals(
      (service.name, service.endpoint.host, service.endpoint.`port+`),
      ("api", "api.internal", 8080)
    )

    val errors = compileErrors("decval.internal.PlanInternal.plan(Nil, Nil)")
    assert(errors.contains("PlanInternal"), errors)
  }

  test("decoders are built outside the library, which cannot forge decoders directly") {
    final case class Limits(burst: Int, label: String)
    val decoder = product[Limits](int, string)
    assertEquals(
      decoder.decode(
        ObjectValue(VectorMap("burst" -> NumberValue(3), "label" -> StringValue("x")))
      ),
      Right(Limits(3, "x"))
    )
    assert(compileErrors("new Decoder(StringType, value => Right(value))").contains("Decoder"))
    val mirror = compileErrors("summon[scala.deriving.Mirror.ProductOf[Decoder[Int]]]")
    assert(mirror.contains("Mirror"), mirror)
    val forged = compileErrors("new Decoder[Int](NumberType, _ => Right(0))")
    assert(forged.contains("constructor Decoder cannot be accessed"), forged)
    assert(
      compileErrors("new ValueCase(StringType) { override val valueType = NumberType }")
        .contains("final")
    )
  }

  test("a model reads text only through its fromText and owns its type names and records") {
    assertEquals(fromText("true", BooleanType), Right(BooleanValue(true)))
    val reader = compileErrors("BooleanType.fromText(\"true\")")
    assert(reader.contains("fromText"), reader)
    val name = compileErrors("new TypeCase(\"date\") { override def toString = \"day\" }")
    assert(name.contains("final"), name)
    val owner = compileErrors(
      "object lax extends JsonModel { override def recorded(r: ValueModel#Recorded) = None }"
    )
    assert(owner.contains("final"), owner)
    val decoding = compileErrors(
      "object lax extends JsonModel { override def decoder(d: SourceDeclaration) = None }"
    )
    assert(decoding.contains("final"), decoding)
  }

}
