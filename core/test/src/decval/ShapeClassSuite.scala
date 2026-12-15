/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

import munit.FunSuite

final class ShapeClassSuite extends FunSuite {

  import TestModel.*

  private val env = source[Resolved]("env")(_ => Right(Map("port" -> SourceValue(NumberValue(80)))))

  test("self aliases and self-types already supplied by inheritance remain loadable") {
    trait Named[F[+_]] { def port: F[Int] }
    trait Safe[F[+_]] extends Named[F] { self: Named[F] =>
      def label = "safe"
    }
    trait Alias[F[+_]] { self =>
      def port: F[Int]; def label = "alias"
    }
    val safe = LoadPlan
      .of[Safe](new Safe[Load[Resolved, FieldLoadError]] {
        def port = env("port").load(int)
      })
      .direct()
      .toOption
      .get
      .value
    val alias = LoadPlan
      .of[Alias](new Alias[Load[Resolved, FieldLoadError]] {
        def port = env("port").load(int)
      })
      .direct()
      .toOption
      .get
      .value
    assertEquals((safe.port, safe.label, alias.port, alias.label), (80, "safe", 80, "alias"))
  }

  test("root and nested shapes reject self-types the loaded value cannot satisfy") {
    val root = compileErrors("""
      trait Tag { def tag: String }
      trait Needs[F[+_]] { self: Tag => def port: F[Int]; def label = tag }
      LoadPlan.of[Needs](new Needs[Load[Resolved, FieldLoadError]] with Tag {
        def tag = "tag"
        def port = env("port").load(int)
      })
    """)
    assert(root.contains("self-type"), root)
    val nested = compileErrors("""
      trait Tag { def tag: String }
      trait Needs[F[+_]] { self: Tag => def port: F[Int]; def label = tag }
      trait Root[F[+_]] { def child: Needs[F] }
      LoadPlan.of[Root](new Root[Load[Resolved, FieldLoadError]] {
        def child = new Needs[Load[Resolved, FieldLoadError]] with Tag {
          def tag = "tag"
          def port = env("port").load(int)
        }
      })
    """)
    assert(nested.contains("child") && nested.contains("self-type"), nested)
  }

  test("a loaded value is an instance of the shape, initialized after its fields") {
    trait Stateful[F[+_]] {
      def port: F[Int]
      val label: String = s"port $port"
      lazy val token    = new Object
      object limits { val text: String = s"[$port]" }
    }
    val loaded = LoadPlan
      .of[Stateful](new Stateful[Load[Resolved, FieldLoadError]] {
        def port = env("port").load(int)
      })
      .direct()
      .toOption
      .get
      .value
    assertEquals((loaded.label, loaded.limits.text), ("port 80", "[80]"))
    assert(loaded.token eq loaded.token, "a lazy val is computed once")
    assert(!java.lang.reflect.Proxy.isProxyClass(loaded.getClass), loaded.getClass.getName)
    assertEquals(loaded.toString, "Stateful(loaded)")
  }

  test("abstract vals and package-qualified members are fields like defs") {
    trait Members[F[+_]] {
      val port: F[Int]
      private[decval] def internalPort: F[Int]
    }
    val loaded = LoadPlan
      .of[Members](new Members[Load[Resolved, FieldLoadError]] {
        val port         = env("port").load(int)
        def internalPort = env("port").load(int)
      })
      .direct()
      .toOption
      .get
      .value
    assertEquals((loaded.port, loaded.internalPort), (80, 80))
  }

  test("groups of the same shape are separate values") {
    trait Endpoint[F[+_]] { def port: F[Int]                                   }
    trait Pair[F[+_]]     { def primary: Endpoint[F]; def replica: Endpoint[F] }
    val ports = source[Resolved]("env")(_ =>
      Right(Map("a" -> SourceValue(NumberValue(1)), "b" -> SourceValue(NumberValue(2))))
    )
    val loaded = LoadPlan
      .of[Pair](new Pair[Load[Resolved, FieldLoadError]] {
        def primary =
          new Endpoint[Load[Resolved, FieldLoadError]] { def port = ports("a").load(int) }
        def replica =
          new Endpoint[Load[Resolved, FieldLoadError]] { def port = ports("b").load(int) }
      })
      .direct()
      .toOption
      .get
      .value
    assertEquals((loaded.primary.port, loaded.replica.port), (1, 2))
    assertEquals(loaded.primary.toString, "Endpoint(loaded)")
  }

  test("shapes may define toString, hashCode and equals") {
    trait Shape[F[+_]] {
      def port: F[Int]
      override def toString: String            = "custom"
      override def hashCode: Int               = 7
      override def equals(other: Any): Boolean = other.isInstanceOf[Shape[?]]
    }
    def load() = LoadPlan
      .of[Shape](new Shape[Load[Resolved, FieldLoadError]] { def port = env("port").load(int) })
      .direct()
      .toOption
      .get
      .value
    val (one, two) = (load(), load())
    assertEquals((one.toString, one.hashCode, one == two), ("custom", 7, true))
  }

  test("an early val and an inherited method both participate in trait initialization") {
    trait Parent[F[+_]] {
      private[decval] def internal: F[Int]
      override def toString: String = "parent"
    }
    trait Child[F[+_]] extends Parent[F] {
      val port: F[Int]
      val initial = (port, internal)
    }
    val loaded = LoadPlan
      .of[Child](new Child[Load[Resolved, FieldLoadError]] {
        val port     = env("port").load(int)
        def internal = env("port").load(int).map(_ + 1)
      })
      .direct()
      .toOption
      .get
      .value
    assertEquals(loaded.initial, (80, 81))
    assertEquals(loaded.toString, "parent")
  }

  test("shapes cannot be sealed or take parameters, which the loaded value could not satisfy") {
    val parameters = compileErrors("""
      trait Shape[F[+_]](name: String) { def port: F[Int] }
      LoadPlan.of[Shape](new Shape[Load[Resolved, FieldLoadError]]("x") { def port = env("port").load(int) })
    """)
    assert(parameters.contains("Blueprint target cannot take parameters"), parameters)
    val sealedShape = compileErrors("""
      sealed trait Shape[F[+_]] { def port: F[Int] }
      LoadPlan.of[Shape](new Shape[Load[Resolved, FieldLoadError]] { def port = env("port").load(int) })
    """)
    assert(sealedShape.contains("Blueprint target cannot be sealed"), sealedShape)
  }

  test("a shape's initializers see abstract vals, at the root and in a nested group") {
    trait Port[F[+_]] { val port: F[Int] }
    trait Labelled[F[+_]] extends Port[F]     { val label: String = s"port $port" }
    trait Root[F[+_]]     extends Labelled[F] { def child: Labelled[F]            }
    val loaded = LoadPlan
      .of[Root](new Root[Load[Resolved, FieldLoadError]] {
        val port  = env("port").load(int)
        def child = new Labelled[Load[Resolved, FieldLoadError]] { val port = env("port").load(int) }
      })
      .direct()
      .toOption
      .get
      .value
    assertEquals((loaded.label, loaded.child.label), ("port 80", "port 80"))
  }

  test("a root of many traits whose vals add up to hundreds still loads") {
    val count  = shapes.WideVals.Count
    val values = (0 until count).map(i => s"v$i" -> SourceValue(NumberValue(i))).toMap
    val wide = source[Resolved]("wide")(keys => Right(values.filter((key, _) => keys.contains(key))))
    val loaded =
      LoadPlan
        .of[shapes.WideVals.All](shapes.WideVals.blueprint(key => wide(key).load(int)))
        .direct()
    val value = loaded.toOption.get.value
    assertEquals((value.v0, value.v299, value.described), (0, 299, "0,299"))
  }

  test("a var field is rejected by name") {
    val errors = compileErrors("""
      trait Shape[F[+_]] { var port: F[Int] }
      LoadPlan.of[Shape](new Shape[Load[Resolved, FieldLoadError]] { var port = env("port").load(int) })
    """)
    assert(errors.contains("port: a field cannot be a var"), errors)
    assert(!errors.contains("port_="), errors)
  }

}
