/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

import decval.internal.FieldMarker

import scala.quoted.*

/**
 * The `LoadPlan.of` macro: discovers a shape's fields and nested groups, binds the blueprint's
 * loaders once, and emits the erased call into `PlanInternal` with a class implementing each shape.
 */
private[decval] object PlanMacros {

  /**
   * Entry point of the `LoadPlan.of` macro.
   */
  def planAsImpl[C[_[+_]]: Type](blueprint: Expr[Any])(using
    Quotes
  ): Expr[LoadPlan[?, ?, C[Resolved]]] =
    new ShapeAnalysis(quotes)
      .planOf(quotes.reflect.TypeRepr.of[C], blueprint)
      .asExprOf[LoadPlan[?, ?, C[Resolved]]]

}

/**
 * Shared by the plans of one macro expansion. Only declarations and type classifications are
 * reusable. Bindings, paths and generated symbols belong to the individual plan.
 */
private[decval] final class ShapeAnalysis[Q <: Quotes & Singleton](val quotes: Q) {

  import quotes.reflect.*

  private val members = scala.collection.mutable.Map.empty[Symbol, List[Symbol]]

  private val results =
    scala.collection.mutable.Map.empty[TypeRepr, Either[String, Option[TypeRepr]]]

  private given Quotes = quotes

  private val marker = TypeRepr.of[FieldMarker].typeSymbol

  /**
   * Abstract members in the owner's declaration order, including unsupported members for
   * diagnostics.
   */
  def declarations(owner: Symbol): List[Symbol] =
    members.getOrElseUpdate(
      owner,
      owner.declarations.filter(m => m.isTerm && m.flags.is(Flags.Deferred))
    )

  /**
   * A leaf (None), a nested shape constructor, or a diagnostic without a plan-specific path.
   */
  def classify(result: TypeRepr): Either[String, Option[TypeRepr]] =
    results.getOrElseUpdate(
      result,
      result.dealias match {
        case AppliedType(tycon, List(_)) if tycon.typeSymbol == marker => Right(None)
        case AppliedType(tycon, List(arg)) if arg.typeSymbol == marker =>
          if (tycon.typeSymbol.flags.is(Flags.Trait)) Right(Some(tycon))
          else Left(s"a nested shape must be a trait (found ${result.show})")
        case _ =>
          Left(s"abstract blueprint member must return F[A] or a shape S[F] (found ${result.show})")
      }
    )

  /**
   * Derives one independent plan for the supplied shape and blueprint.
   */
  def planOf(shape: TypeRepr, blueprint: Expr[Any]): Expr[Any] =
    new LoadAsMacro(this)(shape, blueprint).generateLoadExpression()

}

private final class LoadAsMacro(val analysis: ShapeAnalysis[?])(
  root: analysis.quotes.reflect.TypeRepr,
  blueprintExpr: Expr[Any]
) {

  private given quotes: analysis.quotes.type = analysis.quotes

  import quotes.reflect.*

  private final case class SelectedField(
    name: String,
    loader: Term,
    errorType: TypeRepr,
    mayMiss: Boolean
  )

  // Children precede parents in the group array, so both kinds of getter are indexed reads.
  private final case class Slot(index: Int, tpe: TypeRepr, nested: Boolean)

  private final case class Group(parent: TypeRepr, members: List[(Symbol, Slot)])

  private val internal = Ref(TypeRepr.of[decval.internal.PlanInternal.type].termSymbol)

  private val marker = TypeRepr.of[FieldMarker]

  private val loaderSymbol = TypeRepr.of[Loader].typeSymbol

  private val blueprint = blueprintExpr.asTerm

  // The group bindings and the fields in pre-order; the shapes to implement, each after its groups.
  private val bindings = scala.collection.mutable.ListBuffer.empty[ValDef]

  private val leaves = scala.collection.mutable.ListBuffer.empty[SelectedField]

  private val groups = scala.collection.mutable.ListBuffer.empty[Group]

  // Every member of a `C[Load[F, E]]` blueprint is a loader of the one effect `F`, since `Loader`
  // is invariant in it: applied to a probe type, the blueprint's type constructor names it.
  private val effectType: TypeRepr =
    blueprint.tpe.widen
      .baseType(root.typeSymbol)
      .typeArgs
      .map(
        _.dealias.appliedTo(TypeRepr.of[FieldMarker[Any]]).dealias.baseType(loaderSymbol)
      ) match {
      case List(AppliedType(_, List(effect, _, _, _))) => effect
      case _                                           =>
        report.errorAndAbort(
          s"The blueprint must implement ${root.typeSymbol.name}[Load[F, E]] with loaders for each field, " +
            s"found ${blueprint.tpe.widen.show(using Printer.TypeReprShortCode)}"
        )
    }

  private def describe(path: List[String]): String =
    if (path.isEmpty) "Blueprint target" else s"Nested shape '${path.mkString(".")}'"

  // A shape `S` is a trait over `F[+_]`. A leaf member is `F[A]`, given here by its type in `S[Resolved]`;
  // a group member is another shape over the same `F`, given here by its type constructor, loaded
  // into a nested value and named by its dotted path.
  private def members(
    shape: TypeRepr,
    path: List[String],
    visiting: List[Symbol]
  ): List[(Symbol, Either[TypeRepr, TypeRepr])] = {
    val (inspected, loaded) = (shape.appliedTo(marker), shape.appliedTo(TypeRepr.of[Resolved]))
    val symbol              = inspected.typeSymbol
    if (!symbol.flags.is(Flags.Trait))
      report.errorAndAbort(s"${describe(path)} must be a trait")
    if (visiting.contains(symbol))
      report.errorAndAbort(
        s"Nested shape '${path.mkString(".")}' contains itself: ${symbol.name} cannot nest ${symbol.name}"
      )

    val seen =
      scala.collection.mutable.LinkedHashMap.empty[String, (Symbol, Either[TypeRepr, TypeRepr])]
    val unsupported      = scala.collection.mutable.ListBuffer.empty[String]
    def at(name: String) = (path :+ name).mkString(".")

    def inspect(owner: Symbol): Unit = {
      owner.tree match {
        case definition: ClassDef
            if definition.self.exists(self =>
              !(loaded <:< self.tpt.tpe.substituteTypes(
                owner.declaredTypes.filter(_.flags.is(Flags.Param)),
                loaded.baseType(owner).typeArgs
              ))
            ) =>
          report.errorAndAbort(s"${describe(path)} has an unsupported self-type")
        case _ => ()
      }
      // The loaded value is a class the macro generates, which can neither pass trait parameters
      // nor extend a sealed trait from another file.
      if (
        owner.flags.is(Flags.Trait) && owner.primaryConstructor.paramSymss.flatten.exists(_.isTerm)
      )
        report.errorAndAbort(s"${describe(path)} cannot take parameters (${owner.name} does)")
      if (owner.flags.is(Flags.Sealed))
        report.errorAndAbort(s"${describe(path)} cannot be sealed (${owner.name} is)")
      analysis.declarations(owner).foreach { member =>
        if (member.name.endsWith("_="))
          unsupported += s"${at(member.name.stripSuffix("_="))}: a field cannot be a var"
        else if (member.paramSymss.nonEmpty)
          unsupported += s"${at(member.name)}: abstract blueprint members must be nullary"
        else {
          val returnType = inspected.memberType(member).widenByName
          analysis.classify(returnType) match {
            case Right(None) =>
              seen += member.name -> (member, Left(loaded.memberType(member).widenByName))
            case Right(Some(nested)) => seen += member.name -> (member, Right(nested))
            case Left(reason)        => unsupported += s"${at(member.name)}: $reason"
          }
        }
      }
    }

    inspected.baseClasses.reverse.foreach(inspect)
    seen.keys
      .filter(symbol.methodMember(_).sizeIs > 1)
      .foreach(name => unsupported += s"${at(name)}: config fields cannot be overloaded")

    if (unsupported.nonEmpty)
      report.errorAndAbort(
        s"Unsupported config shape ${symbol.name}:\n" + unsupported.distinct
          .map("  - " + _)
          .mkString("\n")
      )
    if (seen.isEmpty)
      report.errorAndAbort(
        s"${describe(path)} has no loadable fields in ${symbol.name}. Declare a member such as def port: F[Int]."
      )
    seen.values.toList
  }

  // The blueprint and each sub-blueprint are bound once, so construction runs once; each loader is
  // selected once, as its field's argument.
  private def bind(
    parent: Term,
    shape: TypeRepr,
    path: List[String],
    visiting: List[Symbol]
  ): Slot = {
    val implemented = members(shape, path, visiting).map { (member, kind) =>
      val selected   = Select.unique(parent, member.name)
      val memberPath = path :+ member.name
      kind match {
        case Left(loaded) =>
          val loaderType = selected.tpe.widen.baseType(loaderSymbol)
          // A wildcard error (`Loader[F, ?, A, Boolean]`) is not a value type; its upper bound is what
          // the loader may fail with.
          val errorType = loaderType.typeArgs match {
            case List(effect, error, payload, _) if effect =:= effectType && payload <:< loaded =>
              error match {
                case TypeBounds(_, hi) => hi
                case precise           => precise
              }
            case _ =>
              def show(tpe: TypeRepr) = tpe.dealias.show(using Printer.TypeReprShortCode)
              report.errorAndAbort(
                s"Blueprint field '${memberPath.mkString(".")}' must be a decval.Loader in " +
                  s"${show(effectType)} that loads ${show(loaded)} (found ${show(selected.tpe.widen)}) in ${root.typeSymbol.name}"
              )
          }
          leaves += SelectedField(
            memberPath.mkString("."),
            selected,
            errorType,
            !(loaderType.typeArgs.last.dealias.simplified =:= TypeRepr.of[false])
          )
          member -> Slot(leaves.size - 1, loaded, nested = false)
        case Right(nested) =>
          val group = local(s"config_${memberPath.mkString("_")}", selected.tpe.widen)
          bindings += ValDef(group, Some(selected))
          member -> bind(Ref(group), nested, memberPath, shape.typeSymbol :: visiting)
      }
    }
    val parentType = shape.appliedTo(TypeRepr.of[Resolved])
    groups += Group(parentType, implemented)
    Slot(groups.size - 1, parentType, nested = true)
  }

  private def local(name: String, tpe: TypeRepr): Symbol =
    Symbol.newVal(Symbol.spliceOwner, name, tpe, Flags.EmptyFlags, Symbol.noSymbol)

  // `PlanInternal.name[types](args)`.
  private def callInternal(name: String, types: List[TypeRepr], args: List[Term]): Term =
    Apply(TypeApply(Select.unique(internal, name), types.map(Inferred(_))), args)

  /**
   * `(values: Array[Any]) => <the loaded root>`: each group is an instance of a class generated for
   * its shape, built once, children first, and kept in a second array. The classes capture only the
   * two arrays, so a shape of any size fits the platform's constructor limits, and the shape's own
   * initializers already see every value.
   */
  private def builder(configType: TypeRepr): Term =
    Lambda(
      Symbol.spliceOwner,
      MethodType(List("values"))(_ => List(TypeRepr.of[Array[Any]]), _ => configType),
      (owner, params) => {
        val values = params.head.asInstanceOf[Term]
        val nested = groups.init
        val array  =
          Symbol.newVal(
            owner,
            "groups",
            TypeRepr.of[Array[Any]],
            Flags.EmptyFlags,
            Symbol.noSymbol
          )
        def read(slot: Slot): Term = {
          val from = if (slot.nested) Ref(array) else values
          val item = Select.unique(from, "apply").appliedTo(Literal(IntConstant(slot.index)))
          TypeApply(Select.unique(item, "asInstanceOf"), List(Inferred(slot.tpe)))
        }
        val allocated = Option.when(nested.nonEmpty)(
          ValDef(array, Some('{ new Array[Any](${ Expr(nested.size) }) }.asTerm))
        )
        val stored = nested.zipWithIndex.map { (group, index) =>
          Select
            .unique(Ref(array), "update")
            .appliedToArgs(List(Literal(IntConstant(index)), instance(owner, group, read)))
        }
        Block(allocated.toList ++ stored, instance(owner, groups.last, read))
      }
    )

  // `{ class SValues { val v = … }; class SLoaded extends SValues with S[Resolved] { def d = … };
  // new SLoaded }`. Abstract vals live in the base class, whose body runs completely before any of
  // the shape's initializers, so a shape's own `val label = s"$port"` sees `port` even when `port`
  // is a val; an override in `SLoaded` would still be unset then. The base class takes no
  // parameters, so the field count is bounded only by the size of its constructor.
  private def instance(
    owner: Symbol,
    group: Group,
    read: Slot => Term
  ): Term = {
    val parent      = group.parent
    val shapeSymbol = parent.typeSymbol
    val kinds       = group.members.map((member, kind) => member.name -> kind).toMap
    // A package-qualified member keeps its qualifier, which an implementation cannot widen.
    def within(member: Symbol) = member.privateWithin.map(_.typeSymbol).getOrElse(Symbol.noSymbol)
    val (vals, defs)           = group.members.map(_._1).partition(!_.flags.is(Flags.Method))
    // A shape that leaves `toString` to `Object` names itself, never its values.
    val ownString = shapeSymbol
      .methodMember("toString")
      .exists(method =>
        method.paramSymss.flatten.isEmpty && method.owner != defn.ObjectClass &&
          method.owner != defn.AnyClass
      )

    val base = Option.when(vals.nonEmpty) {
      val cls = Symbol.newClass(
        owner,
        s"${shapeSymbol.name}Values",
        parents = List(TypeRepr.of[Object]),
        decls = cls =>
          vals.map(member =>
            Symbol
              .newVal(cls, member.name, parent.memberType(member), Flags.EmptyFlags, within(member))
          ),
        selfType = None
      )
      val body = cls.declarations
        .filter(_.isTerm)
        .filterNot(_.isClassConstructor)
        .map(declared => ValDef(declared, Some(read(kinds(declared.name)))))
      cls -> ClassDef(cls, List(TypeTree.of[Object]), body)
    }
    val superType = base.fold(TypeRepr.of[Object])((cls, _) => cls.typeRef)

    val cls = Symbol.newClass(
      owner,
      s"${shapeSymbol.name}Loaded",
      parents = List(superType, parent),
      decls = cls =>
        defs.map(member =>
          Symbol
            .newMethod(cls, member.name, parent.memberType(member), Flags.Override, within(member))
        ) ++ Option.unless(ownString)(
          Symbol.newMethod(
            cls,
            "toString",
            MethodType(Nil)(_ => Nil, _ => TypeRepr.of[String]),
            Flags.Override,
            Symbol.noSymbol
          )
        ),
      selfType = None
    )
    val body = cls.declarations.filter(_.isTerm).filterNot(_.isClassConstructor).map { declared =>
      kinds.get(declared.name) match {
        case None =>
          DefDef(declared, _ => Some(Literal(StringConstant(s"${shapeSymbol.name}(loaded)"))))
        case Some(kind) => DefDef(declared, _ => Some(read(kind)))
      }
    }
    val superTree = base.fold[Tree](TypeTree.of[Object])((baseClass, _) =>
      Apply(Select(New(TypeIdent(baseClass)), baseClass.primaryConstructor), Nil)
    )
    val definition = ClassDef(cls, List(superTree, Inferred(parent)), body)
    val created    =
      Typed(Apply(Select(New(TypeIdent(cls)), cls.primaryConstructor), Nil), Inferred(parent))
    Block(base.map(_._2).toList :+ definition, created)
  }

  /**
   * Emits the plan: bindings for the blueprint, each sub-blueprint and each loader, then the erased
   * `PlanInternal.plan` call with the builder of the loaded value.
   */
  def generateLoadExpression(): Expr[Any] = {
    val blueprintVal = local("config_blueprint", blueprint.tpe.widen)
    val configType   = root.appliedTo(TypeRepr.of[Resolved])
    bind(Ref(blueprintVal), root, Nil, Nil)
    // A group member and a member whose name contains a dot could otherwise share a field name.
    val names = leaves.toList.map(_.name)
    if (names.distinct.sizeIs < names.size)
      report.errorAndAbort(
        s"Config field names must be unique: ${names.diff(names.distinct).mkString(", ")}"
      )
    val errorType = unionType(
      leaves.toList
        .map(_.errorType) ++ Option.when(leaves.exists(_.mayMiss))(TypeRepr.of[Missing]).toList
    )
    val fieldType = TypeRepr.of[decval.internal.PlanField].appliedTo(List(effectType, errorType))
    val entries   = fieldType.asType match {
      case '[t] =>
        val fields = leaves.toList.map { field =>
          val args = List(Expr(field.name).asTerm, field.loader, Expr(field.mayMiss).asTerm)
          callInternal("field", List(effectType, field.errorType), args).asExprOf[t]
        }
        // For wide plans each thunk gives its batch a separate JVM method below 64 KiB.
        // Small plans can construct their field sequence directly.
        if (fields.sizeIs <= 512) Expr.ofSeq(fields).asTerm
        else {
          val batches = fields.grouped(128).map { batch =>
            '{ () => ${ Expr.ofSeq(batch) } }
          }
          '{ ${ Expr.ofSeq(batches.toList) }.iterator.flatMap(batch => batch()).toVector }.asTerm
        }
    }
    val call = callInternal(
      "plan",
      List(effectType, errorType, configType),
      List(entries, builder(configType))
    )
    val blueprintBinding = ValDef(blueprintVal, Some(blueprint.changeOwner(blueprintVal)))
    Block(blueprintBinding :: bindings.toList, call).asExpr
  }

  // Avoid simplifying the same error type once per field in a homogeneous plan.
  private def unionType(types: List[TypeRepr]): TypeRepr =
    types.distinct.map(_.dealias.simplified).reduceLeft(OrType(_, _)).simplified

}
