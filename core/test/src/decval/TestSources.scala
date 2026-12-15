/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

import TestModel.*

/**
 * Application-defined fixture labels; no production code assigns semantics to these names.
 */
object TestSources {

  /**
   * A source that is only ever named, never read.
   */
  def ref(label: String): Source[Resolved] = source[Resolved](label)(_ => Right(Map.empty))

  val env = ref("environment")

  val file = ref("file")

  val store = ref("store")

  val privateSource = ref("private")

  val constant = ref("constant")

  object location {

    def Environment(key: String) = SourceKey(env, key)

    def ConfigMap(key: String) = SourceKey(file, key)

    def Database(key: String) = SourceKey(store, key)

    def SecretManager(key: String) = SourceKey(privateSource, key)

    val Hardcoded = SourceKey(constant, "")

  }

  object declaration {

    def environment(key: String, valueType: ValueType, sensitive: Boolean = false) =
      SourceDeclaration(
        location.Environment(key),
        new Decoder(valueType, Right(_)),
        sensitive,
        true
      )

    def configMap(key: String, valueType: ValueType, sensitive: Boolean = false) =
      SourceDeclaration(location.ConfigMap(key), new Decoder(valueType, Right(_)), sensitive, true)

    def database(key: String, valueType: ValueType, sensitive: Boolean = false) =
      SourceDeclaration(location.Database(key), new Decoder(valueType, Right(_)), sensitive, true)

    def secretManager(key: String) =
      SourceDeclaration(location.SecretManager(key), new Decoder(StringType, Right(_)), true, false)

    def hardcoded(valueType: ValueType, sensitive: Boolean) =
      SourceDeclaration(location.Hardcoded, new Decoder(valueType, Right(_)), sensitive, true)

  }

  object resolution {

    def Environment(key: String, value: Value) =
      Resolution(location.Environment(key), Some(Recorded(value)), Map.empty, None)

    def ConfigMap(key: String, value: Value) =
      Resolution(location.ConfigMap(key), Some(Recorded(value)), Map.empty, None)

    def Database(key: String, value: Value, metadata: Map[String, String]) =
      Resolution(location.Database(key), Some(Recorded(value)), metadata, None)

    def SecretManager(key: String, version: Option[String]) =
      Resolution(location.SecretManager(key), None, Map.empty, version)

    val Hardcoded = Resolution(location.Hardcoded, None, Map.empty, None)

  }

}
