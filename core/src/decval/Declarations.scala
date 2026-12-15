/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

/**
 * One field of a plan: its dotted name and every location it may be read from, in fallback order.
 * This is the inventory a plan knows before any read.
 */
final case class FieldDeclaration(
  field: String,
  sources: Vector[SourceDeclaration]
)

/**
 * The declaration's decoder belongs to its model; a model recovers its own with `decoder`. Each
 * standard loader creates a distinct decoder here, preserving declaration identity.
 */
final case class SourceDeclaration(
  source: SourceKey[?],
  decoder: ValueModel#Decoder[Any],
  sensitive: Boolean,
  recordValue: Boolean
)
