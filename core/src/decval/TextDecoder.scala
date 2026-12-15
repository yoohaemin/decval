/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package decval

/**
 * A fallible text parser shared by models, text locations and object keys. Distinct object keys
 * that decode to the same value are rejected by `mapOf`.
 */
type TextDecoder[+A] = String => Either[DecodeError, A]
