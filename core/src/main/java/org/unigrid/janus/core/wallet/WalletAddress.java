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

package org.unigrid.janus.core.wallet;

import java.math.BigDecimal;
import java.util.Optional;
import org.unigrid.janus.core.hedgehog.AddressBalance;

/**
 * One address of the wallet and what is known of it. A new address is one of the recovery phrase; a legacy
 * address is one whose key came from the frozen chain. The balance is what Hedgehog reported, or what the mint
 * storage spork promises a new address, and nothing when neither knows of the address.
 */
public record WalletAddress(String address, Kind kind, Standing standing, BigDecimal balance, int transactionCount) {

	public enum Kind {
		EVM,
		LEGACY
	}

	/** The order of the standings is the order the wallet lists its legacy addresses in. */
	public enum Standing {
		FUNDED,
		HISTORY_ONLY,
		NEVER_USED
	}

	static WalletAddress of(String address, Kind kind, Optional<AddressBalance> known) {
		final BigDecimal balance = known.map(AddressBalance::balance).orElse(BigDecimal.ZERO);
		final int transactionCount = known.map(AddressBalance::transactionCount).orElse(0);

		return new WalletAddress(address, kind, standing(balance, transactionCount), balance, transactionCount);
	}

	private static Standing standing(BigDecimal balance, int transactionCount) {
		if (balance.signum() > 0) {
			return Standing.FUNDED;
		}

		return transactionCount > 0 ? Standing.HISTORY_ONLY : Standing.NEVER_USED;
	}

	/**
	 * Funds with no history behind them are a mint the chain has not made yet.
	 */
	public boolean awaitingMint() {
		return standing == Standing.FUNDED && transactionCount == 0;
	}
}
