/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

import munit.FunSuite

import zio.Chunk

final class BytesChunkSuite extends FunSuite {

  object chunks extends JsonModel with Bytes with ZIOBytes

  test("bytes decode to a ZIO chunk") {
    import chunks.*
    val raw = Array[Byte](0, 1, 2, 127, -128)
    assertEquals(
      byteChunk.decode(BytesValue(raw.toVector)),
      Right(Chunk.fromArray(raw))
    )
  }

}
