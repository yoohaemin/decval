/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

/**
 * The JSON tree: string, arbitrary-precision number, boolean, null, array, object. Mix in
 * `JsoniterJsonParsing` to read structured values from text.
 */
trait JsonModel
    extends Strings
    with BigDecimalNumbers
    with Booleans
    with Nulls
    with Arrays
    with Objects
    with JavaTime

/**
 * Flat key→string stores (env, properties, ConfigMap, …): scalars parsed from text, structure from
 * blueprint keys.
 */
trait FlatModel extends Strings with BigDecimalNumbers with Booleans with JavaTime with TextSources

// Top-level vals keep the singleton paths stable without generating object class files
// that differ from their traits only in case.
/**
 * The JSON model with no parser, ready for sources that supply values natively.
 */
val jsonModel: JsonModel = new JsonModel {}

/**
 * The flat model, ready to use: `flatModel.source("env")(...)`.
 */
val flatModel: FlatModel = new FlatModel {}
