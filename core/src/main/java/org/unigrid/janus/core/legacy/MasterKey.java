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

import java.nio.ByteBuffer;

/**
 * The mkey record of an encrypted wallet: the master key every private key is encrypted under, itself encrypted
 * under the passphrase, with the salt and number of rounds the passphrase is hashed with. The rounds differ from
 * wallet to wallet, as the daemon timed the computer when the wallet was encrypted.
 */
record MasterKey(byte[] crypted, byte[] salt, int rounds) {
	/* SHA-512, the only method the legacy daemon wrote or could read (crypter.cpp); 1 is a scrypt it never had. */
	private static final int SHA512_METHOD = 0;
	private static final int SALT_SIZE = 8;
	/* A master key is 32 bytes, so padded and encrypted it is always 48. */
	private static final int CRYPTED_SIZE = 48;
	private static final String METHOD = "its keys are encrypted with method %s, which the legacy wallet never used";
	private static final String CRYPTED = "its master key is %d bytes encrypted, where it is always %d";
	private static final String SALT = "its master key has a salt of %d bytes";
	private static final String ROUNDS = "its master key asks for %d rounds";

	/**
	 * Reads the record's value, refusing what the legacy daemon itself would refuse to open, and an encrypted master
	 * key of a length that could never decrypt, which would otherwise read as a wrong passphrase however often the
	 * right one is typed.
	 */
	static MasterKey parse(final byte[] value) {
		final ByteBuffer record = WalletRecords.littleEndian(value);
		final byte[] crypted = WalletRecords.lengthPrefixed(record);
		final byte[] salt = WalletRecords.lengthPrefixed(record);
		final int method = record.getInt();
		final long rounds = Integer.toUnsignedLong(record.getInt());

		if (method != SHA512_METHOD) {
			throw new IllegalArgumentException(METHOD.formatted(Integer.toUnsignedString(method)));
		}

		if (crypted.length != CRYPTED_SIZE) {
			throw new IllegalArgumentException(CRYPTED.formatted(crypted.length, CRYPTED_SIZE));
		}

		if (salt.length != SALT_SIZE) {
			throw new IllegalArgumentException(SALT.formatted(salt.length));
		}

		if (rounds < 1 || rounds > Integer.MAX_VALUE) {
			throw new IllegalArgumentException(ROUNDS.formatted(rounds));
		}

		return new MasterKey(crypted, salt, (int) rounds);
	}
}
