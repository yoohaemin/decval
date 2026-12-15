/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

/**
 * Model-independent, so it can sit inside every loader's error type; type names are rendered by the
 * model. Type names and field segments are public identifiers. An `Invalid` message at an ordinary
 * declared location appears in load summaries. Use a public explanation of the constraint, never
 * the rejected input, a dynamic map key or an exception message.
 */
enum DecodeError {

  case Expected(expected: String, actual: String)

  case Invalid(message: String)

  case At(segment: DecodeSegment, cause: DecodeError)

}

/**
 * A declared product field or a zero-based array index. Never put input data in a field label.
 */
enum DecodeSegment {

  case Field(name: String)

  case Index(index: Int)

}
