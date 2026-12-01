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

package org.unigrid.janus.ui.view;

/**
 * How the addresses listed stand on the ledger, named as the dashboard names them; the key is the colour of its
 * ring.
 */
public enum AddressStanding {
	ALL("All addresses", null),
	FUNDED("Holding funds", "funded"),
	HISTORY("History only", "history"),
	UNUSED("Never used", "unused");

	private final String label;
	private final String key;

	AddressStanding(final String label, final String key) {
		this.label = label;
		this.key = key;
	}

	public String label() {
		return label;
	}

	/** The colour of the ring the dashboard draws for this standing, and none when it names all of them. */
	public String key() {
		return key;
	}

	/** The values a control sends to show this standing, as htmx takes them. */
	public String vals() {
		return "{\"standing\":\"" + name() + "\"}";
	}
}
