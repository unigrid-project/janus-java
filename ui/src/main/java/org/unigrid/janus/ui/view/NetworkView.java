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

import org.unigrid.oriel.server.action.View;

/**
 * Whether Hedgehog reaches the network, shown in the top bar, which asks for it again every ten seconds. Until
 * a ready Hedgehog has said, nothing is shown, though the hidden chip keeps asking so that it can appear. The
 * window is drawn again too often for ten seconds to pass in between, so the chip drawn with it also asks as
 * soon as it is in place; the chip that answers its question must not, or it would ask without end.
 */
public record NetworkView(Reach reach, boolean inWindow) implements View {
	public enum Reach {
		UNKNOWN,
		CONNECTED,
		DISCONNECTED;

		public static Reach of(final boolean connected) {
			return connected ? CONNECTED : DISCONNECTED;
		}
	}

	public boolean known() {
		return reach != Reach.UNKNOWN;
	}

	public boolean connected() {
		return reach == Reach.CONNECTED;
	}

	public String trigger() {
		return inWindow ? "load, every 10s" : "every 10s";
	}

	@Override
	public String template() {
		return "fragments/network :: network";
	}
}
