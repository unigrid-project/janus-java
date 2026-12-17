/*
    The Janus Wallet
    Copyright © 2021-2026 Stiftelsen The Unigrid Foundation

    This program is free software: you can redistribute it and/or modify it under the terms of the
    addended GNU Affero General Public License as published by the Free Software Foundation, version 3
    of the License (see COPYING and COPYING.addendum).

    This program is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without
    even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
    GNU Affero General Public License for more details.

    You should have received an addended copy of the GNU Affero General Public License with this program.
    If not, see <http://www.gnu.org/licenses/> and <https://github.com/unigrid-project/janus-java>.
*/

package org.unigrid.janus.core.legacy;

import java.util.Collection;
import java.util.function.Supplier;

/**
 * Something that holds a secret and can zero it: a private key, a record copied out of a wallet. The secret-holding
 * types of the legacy reader share it, so each is wiped the same way, alone or as a whole collection.
 */
interface Wipeable {
	/** Zeroes the secret held. */
	void wipe();

	/** Wipes every one of them. */
	static void all(final Collection<? extends Wipeable> held) {
		held.forEach(Wipeable::wipe);
	}

	/**
	 * The result of the work, or, if the work throws, every one made so far wiped before the failure goes on to the
	 * caller: whatever was made towards a result that is never returned would otherwise be dropped unwiped.
	 */
	static <T> T orWipe(final Collection<? extends Wipeable> made, final Supplier<T> work) {
		try {
			return work.get();
		} catch (RuntimeException e) {
			all(made);
			throw e;
		}
	}
}
