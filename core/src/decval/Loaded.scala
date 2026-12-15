/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

/**
 * A successfully loaded shape together with where every field came from.
 */
final case class Loaded[+A](
  value: A,
  resolutions: Vector[ResolvedField]
) {

  override def toString: String = s"Loaded(fields=${resolutions.size})"

}

/**
 * One field's declaration paired with the resolution that satisfied it.
 */
final case class ResolvedField(
  declaration: FieldDeclaration,
  resolution: Resolution
)

/**
 * Provenance of one value: the location that answered, the value as recorded by its model (absent
 * when the declaration asked not to record), and the source's metadata and version.
 */
final case class Resolution(
  source: SourceKey[?],
  value: Option[ValueModel#Recorded],
  metadata: Map[String, String],
  version: Option[String]
) {

  override def toString: String = "Resolution(<hidden>)"

}
