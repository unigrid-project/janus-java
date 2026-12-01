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
 * Where a page stands among the pages of a list shown a few at a time. The page asked for is kept between the
 * first and the last there are.
 */
public record Pager(int number, int pages, int matches, int size) {

	public static Pager of(int matches, int requested, int size) {
		final int pages = Math.max(1, (matches + size - 1) / size);

		return new Pager(Math.min(Math.max(1, requested), pages), pages, matches, size);
	}

	/** Where the shown ones begin among the matches, counting from zero. */
	public int from() {
		return (number - 1) * size;
	}

	/** Where they end, short of the end of the matches on the last page. */
	public int to() {
		return Math.min(matches, from() + size);
	}

	public boolean paged() {
		return pages > 1;
	}

	public boolean hasPrevious() {
		return number > 1;
	}

	public boolean hasNext() {
		return number < pages;
	}

	public boolean none() {
		return matches == 0;
	}

	public String previousVals() {
		return vals(number - 1);
	}

	public String nextVals() {
		return vals(number + 1);
	}

	/** Which of the matches are shown, as "6–10 of 12". */
	public String range() {
		return Amounts.count(from() + 1) + "–" + Amounts.count(to()) + " of " + Amounts.count(matches);
	}

	private static String vals(final int page) {
		return "{\"page\":\"" + page + "\"}";
	}
}
