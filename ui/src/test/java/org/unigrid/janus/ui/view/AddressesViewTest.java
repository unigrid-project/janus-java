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

import java.util.List;
import net.jqwik.api.Example;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;
import org.unigrid.janus.ui.view.AddressesView.Line;
import org.unigrid.janus.ui.view.AddressesView.Tally;
import org.unigrid.oriel.server.template.Templates;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class AddressesViewTest {
	private static final List<Tally> STANDINGS = List.of(
		new Tally("All addresses", "4", AddressStanding.ALL.vals(), false, null, false),
		new Tally("Holding funds", "2", AddressStanding.FUNDED.vals(), true, "funded", false),
		new Tally("History only", "1", AddressStanding.HISTORY.vals(), false, "history", false),
		new Tally("Never used", "0", AddressStanding.UNUSED.vals(), false, "unused", true)
	);

	private static final List<Tally> KINDS = List.of(
		new Tally("All", "10", AddressKind.ALL.vals(), true, null, false),
		new Tally("New", "3", AddressKind.NEW.vals(), false, null, false),
		new Tally("Legacy", "7", AddressKind.LEGACY.vals(), false, null, false)
	);

	private static final List<Line> LINES = List.of(
		new Line("New · from your recovery phrase", "Hone", "new", "New", "funded", "Awaiting mint", "1,000.00",
			true),
		new Line(null, "H6stk", "legacy", "Legacy", "history", "History only", "0.00", false),
		new Line(null, "Hnew", "legacy", "Legacy", "unused", "Never used", null, false)
	);

	private final Templates templates = new Templates(false);

	private static AddressesView view(final String query, final List<Tally> kinds, final List<Line> lines,
		final Pager pager, final boolean filtered) {

		return new AddressesView(query, AddressKind.ALL, AddressStanding.FUNDED,
			STANDINGS, kinds, new AddressesBodyView(lines, pager, filtered),
			"3,172,666", "This wallet has no new addresses."
		);
	}

	private Document render(final AddressesView view) {
		return Jsoup.parseBodyFragment(templates.render(view));
	}

	@Example
	public void shouldListEachAddressWithHowItStandsAndWhatItHolds() {
		final Document html = render(view("", KINDS, LINES, Pager.of(3, 1, 25), false));

		assertEquals(List.of("addresses__row addresses__row--funded", "addresses__row addresses__row--history",
			"addresses__row addresses__row--unused"), html.select(".addresses__row").eachAttr("class")
		);
		assertEquals(List.of("Hone", "H6stk", "Hnew"), html.select(".addresses__text").eachText());
		assertEquals(List.of("New", "Legacy", "Legacy"), html.select(".addresses__badge").eachText());
		assertEquals(List.of("addresses__badge addresses__badge--new",
			"addresses__badge addresses__badge--legacy", "addresses__badge addresses__badge--legacy"),
			html.select(".addresses__badge").eachAttr("class")
		);
		assertEquals(List.of("1,000.00 UGD", "0.00 UGD"),
			html.select(".addresses__balance:not(.addresses__balance--none)").eachText()
		);
		assertEquals(List.of("—"), html.select(".addresses__balance--none").eachText());
		assertEquals("Balances as of frozen block 3,172,666 · This wallet has no new addresses.",
			html.selectFirst(".addresses__foot").text()
		);
	}

	@Example
	public void shouldHeadTheListWhereTheKindOpens() {
		assertEquals(List.of("New · from your recovery phrase"),
			render(view("", KINDS, LINES, Pager.of(3, 1, 25), false)).select(".ledger__month").eachText()
		);
	}

	@Example
	public void shouldOfferTheKindsOnlyForAWalletOfBoth() {
		final Document mixed = render(view("", KINDS, LINES, Pager.of(3, 1, 25), false));

		assertEquals(List.of("All", "New", "Legacy"),
			mixed.select(".addresses__kinds .filter").stream().map(Element::ownText).toList()
		);
		assertEquals(List.of("10", "3", "7"), mixed.select(".addresses__count").eachText());
		assertEquals("{\"kind\":\"ALL\"}", mixed.selectFirst(".filter--active").attr("hx-vals"));
		assertTrue(render(view("", List.of(), LINES, Pager.of(3, 1, 25), false)).select(".addresses__kinds")
			.isEmpty()
		);
	}

	@Example
	public void shouldMarkTheChosenStandingAndDisableTheOneThatCountsNothing() {
		final Document html = render(view("", KINDS, LINES, Pager.of(3, 1, 25), false));
		final Elements summaries = html.select(".summary");

		assertEquals(List.of("All addresses", "Holding funds", "History only", "Never used"),
			html.select(".summary__label").eachText()
		);
		assertEquals(List.of("4", "2", "1", "0"), html.select(".summary__value").eachText());
		assertEquals("{\"standing\":\"FUNDED\"}", html.selectFirst(".summary--active").attr("hx-vals"));
		assertFalse(html.select(".summary--active").select(".dashboard__key--funded").isEmpty());
		assertTrue(summaries.get(3).hasAttr("disabled"));
		assertFalse(summaries.get(1).hasAttr("disabled"));
	}

	@Example
	public void shouldOpenTheActivityOnlyOfAnAddressThatHasSome() {
		final Document html = render(view("", KINDS, LINES, Pager.of(3, 1, 25), false));
		final Element activity = html.selectFirst(".addresses__activity");

		assertEquals(1, html.select(".addresses__activity").size());
		assertEquals("/action/activity", activity.attr("hx-post"));
		assertEquals("{\"filter\":\"ALL\",\"q\":\"Hone\"}", activity.attr("hx-vals"));
	}

	@Example
	public void shouldOfferToCopyEachAddressItLists() {
		final Document html = render(view("", KINDS, LINES, Pager.of(3, 1, 25), false));

		assertEquals(List.of("Hone", "H6stk", "Hnew"), html.select(".addresses__copy").eachAttr("data-copy"));
		assertEquals("Copy H6stk", html.select(".addresses__copy").get(1).attr("aria-label"));
	}

	@Example
	public void shouldReplaceOnlyTheListWhenPagingOrFiltering() {
		final Document html = render(view("", KINDS, LINES, Pager.of(4222, 1, 25), false));

		assertEquals("1–25 of 4,222", html.selectFirst(".addresses__range").text());

		for (final Element control : List.of(html.selectFirst(".addresses__head input[name=aq]"),
			html.selectFirst(".addresses__previous"), html.selectFirst(".addresses__next"))) {

			assertEquals("/action/addresses-page", control.attr("hx-post"));
			assertEquals("#addresses-body", control.attr("hx-target"));
			assertEquals("outerHTML", control.attr("hx-swap"));
		}

		assertTrue(html.select("#addresses-body input[name=aq]").isEmpty());
		assertTrue(html.selectFirst(".addresses__previous").hasAttr("disabled"));
		assertFalse(html.selectFirst(".addresses__next").hasAttr("disabled"));
	}

	@Example
	public void shouldShowNoPagerButtonsForASinglePage() {
		final Document html = render(view("", List.of(), LINES, Pager.of(3, 1, 25), false));

		assertEquals("1–3 of 3", html.selectFirst(".addresses__range").text());
		assertTrue(html.select(".addresses__previous, .addresses__next").isEmpty());
	}

	@Example
	public void shouldTellAnEmptyWalletFromAFilterThatMatchedNothing() {
		final Document empty = render(view("", List.of(), List.of(), Pager.of(0, 1, 25), false));

		assertEquals("This wallet has no addresses.", empty.selectFirst(".ledger__empty").text());
		assertTrue(empty.select(".addresses__bar").isEmpty());
		assertEquals("No address matches your filter.",
			render(view("zzz", List.of(), List.of(), Pager.of(0, 1, 25), true)).selectFirst(".ledger__empty")
				.text()
		);
	}

	@Example
	public void shouldEscapeWhatIsTypedIntoTheFilterBox() {
		assertTrue(templates.render(view("<\"", List.of(), LINES, Pager.of(3, 1, 25), false))
			.contains("value=\"&lt;&quot;\"")
		);
	}
}
