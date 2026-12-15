/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

import scala.quoted.*

import zio.{ Tag, UIO }

/**
 * The `ZIOAccess.views` macro: finds the views of an aggregate shape and builds each one's plan
 * from the one blueprint, with the tag of its `View` type.
 */
private[decval] object ViewsMacros {

  /**
   * Entry point of the `views` macro.
   */
  def viewsImpl[C[_[+_]]: Type](blueprint: Expr[Any])(using Quotes): Expr[Views[C, ?]] = {
    import quotes.reflect.*

    // A shape applied to this marker tells the shapes `C` extends from other base traits: a shape's
    // one type argument is `C`'s own effect parameter.
    val marker  = TypeRepr.of[decval.internal.FieldMarker]
    val applied = TypeRepr.of[C].appliedTo(marker)
    if (!applied.typeSymbol.flags.is(Flags.Trait))
      report.errorAndAbort(s"${applied.typeSymbol.name} must be a trait")

    val analysis                                  = new ShapeAnalysis(quotes)
    def abstractMembers(shape: TypeRepr): Boolean =
      shape
        .appliedTo(marker)
        .baseClasses
        .exists(owner => analysis.declarations(owner).nonEmpty)

    def isShape(symbol: Symbol): Boolean =
      symbol.flags.is(Flags.Trait) &&
        !symbol.primaryConstructor.paramSymss.flatten.exists(_.isTerm) &&
        (symbol.declaredTypes.filter(_.flags.is(Flags.Param)) match {
          case List(parameter) =>
            symbol.typeRef.memberType(parameter) match {
              case TypeBounds(_, lambda: TypeLambda) =>
                lambda.paramNames.sizeIs == 1 && lambda.paramVariances.head.is(Flags.Covariant)
              case _ => false
            }
          case _ => false
        })

    // Only ancestors may be skipped. The first entry drives startup validation.
    val ancestors = applied.baseClasses.filterNot(_ == applied.typeSymbol).flatMap { symbol =>
      applied.baseType(symbol) match {
        case AppliedType(shape, List(argument))
            if argument =:= marker && isShape(symbol) && abstractMembers(shape) =>
          Some(shape)
        case _ => None
      }
    }

    val effect                                    = TypeRepr.of[UIO]
    def summon(tpe: TypeRepr, what: String): Term =
      Implicits.search(tpe) match {
        case found: ImplicitSearchSuccess  => found.tree
        case failed: ImplicitSearchFailure =>
          report.errorAndAbort(s"No $what: ${failed.explanation}")
      }

    val bound = Symbol.newVal(
      Symbol.spliceOwner,
      "views_blueprint",
      blueprint.asTerm.tpe.widen,
      Flags.EmptyFlags,
      Symbol.noSymbol
    )
    val views = (TypeRepr.of[C] :: ancestors).map { shape =>
      val plan                  = analysis.planOf(shape, Ref(bound).asExpr).asTerm
      val (query, error, value) =
        plan.tpe.widen.baseType(TypeRepr.of[decval.LoadPlan].typeSymbol).typeArgs match {
          case List(query, error, value) => (query, error, value)
          case _                         => report.errorAndAbort(s"Not a plan: ${plan.tpe.show}")
        }
      val viewType = TypeRepr.of[View].appliedTo(List(effect, value))
      // Plans in `ZIOAccess`'s effect run on it whether or not its givens are imported.
      val runner =
        if (query.appliedTo(TypeRepr.of[Int]) =:= TypeRepr.of[UIO[Int]])
          Ref(TypeRepr.of[ZIOAccess.type].termSymbol)
        else
          summon(
            TypeRepr.of[QueryRunner].appliedTo(List(effect, query)),
            s"runner of ${shape.typeSymbol.name}'s plan as UIO"
          )
      val tag  = summon(TypeRepr.of[Tag].appliedTo(viewType), s"Tag of ${viewType.show}")
      val cls  = TypeApply(Ref(defn.Predef_classOf), List(Inferred(value)))
      val call = Apply(
        TypeApply(
          Select.unique(Ref(TypeRepr.of[Views.type].termSymbol), "entry"),
          List(Inferred(query), Inferred(error), Inferred(value))
        ),
        List(plan, cls, runner, tag)
      )
      // Each view's plan is its own method body, so an aggregate of any number of views stays
      // within the platform's method size.
      val entry = Lambda(
        Symbol.spliceOwner,
        MethodType(Nil)(_ => Nil, _ => TypeRepr.of[Views.Entry]),
        (method, _) => call.changeOwner(method)
      )
      (viewType, entry.asExprOf[() => Views.Entry])
    }

    views.map(_._1).reduceLeft(AndType(_, _)).asType match {
      case '[env] =>
        val result = '{ Views.of[C, env](Vector(${ Varargs(views.map(_._2)) }*)) }
        Block(List(ValDef(bound, Some(blueprint.asTerm.changeOwner(bound)))), result.asTerm)
          .asExprOf[Views[C, ?]]
    }
  }

}
