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

import net.jqwik.api.Example;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class PagerTest {
	@Example
	public void shouldKeepThePageAskedForBetweenTheFirstAndTheLastThereAre() {
		assertEquals(1, Pager.of(12, 0, 5).number());
		assertEquals(1, Pager.of(12, -4, 5).number());
		assertEquals(3, Pager.of(12, 99, 5).number());
		assertEquals(3, Pager.of(12, 1, 5).pages());
		assertEquals(1, Pager.of(0, 5, 5).number());
		assertEquals(1, Pager.of(0, 5, 5).pages());
	}

	@Example
	public void shouldSayWhereTheShownOnesBeginAndEnd() {
		final Pager middle = Pager.of(12, 2, 5);
		final Pager last = Pager.of(12, 3, 5);

		assertEquals(5, middle.from());
		assertEquals(10, middle.to());
		assertEquals(10, last.from());
		assertEquals(12, last.to());
	}

	@Example
	public void shouldSayTheRangeOfThePageWithGroupedNumbers() {
		assertEquals("6–10 of 12", Pager.of(12, 2, 5).range());
		assertEquals("26–50 of 312,804", Pager.of(312804, 2, 25).range());
	}

	@Example
	public void shouldSendTheReaderToThePageBeforeAndAfter() {
		final Pager middle = Pager.of(12, 2, 5);

		assertEquals("{\"page\":\"1\"}", middle.previousVals());
		assertEquals("{\"page\":\"3\"}", middle.nextVals());
	}

	@Example
	public void shouldPageOnlyWhenThereIsMoreThanOnePage() {
		final Pager middle = Pager.of(12, 2, 5);

		assertTrue(middle.paged());
		assertTrue(middle.hasPrevious());
		assertTrue(middle.hasNext());
		assertFalse(Pager.of(5, 1, 5).paged());
		assertFalse(Pager.of(12, 1, 5).hasPrevious());
		assertFalse(Pager.of(12, 3, 5).hasNext());
	}

	@Example
	public void shouldSayWhenThereIsNothingToPage() {
		final Pager empty = Pager.of(0, 1, 5);

		assertTrue(empty.none());
		assertFalse(empty.paged());
		assertFalse(empty.hasPrevious());
		assertFalse(empty.hasNext());
		assertEquals("1–0 of 0", empty.range());
	}
}
