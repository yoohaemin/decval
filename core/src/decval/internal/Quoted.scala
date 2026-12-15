/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval.internal

/**
 * The one definition of safe text: quoted, with quotes, backslashes and every control character
 * (C0, DEL and C1) and Unicode line/paragraph separators escaped, so a value or key can neither
 * break the line it is printed on nor fake its structure.
 */
private[decval] object Quoted {

  /**
   * `value` as a quoted, escaped string literal.
   */
  def apply(value: String): String =
    value.flatMap {
      case '"'                                                            => "\\\""
      case '\\'                                                           => "\\\\"
      case char if char.isControl || char == '\u2028' || char == '\u2029' => f"\\u${char.toInt}%04x"
      case char                                                           => char.toString
    }.mkString("\"", "", "\"")

}
