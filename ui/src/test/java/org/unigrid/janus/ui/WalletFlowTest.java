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

package org.unigrid.janus.ui;

import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;
import org.unigrid.janus.core.hedgehog.AddressTransaction;
import org.unigrid.janus.core.hedgehog.EntryKind;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.unigrid.janus.ui.FlowSupport.entry;
import static org.unigrid.janus.ui.FlowSupport.settle;

public class WalletFlowTest {
	private static final String ACTIVITY = "button.app__tab[hx-post=/action/activity]";
	private static final String ADDRESSES = "button.app__tab[hx-post=/action/addresses]";
	private static final String FUNDED = ".stat[hx-post=/action/dashboard]";
	private static final String REFRESH = ".refresh";
	private static final String REFRESHED = ".refresh [hx-post=/action/wallet-status]";
	private static final String LEDGER = ".app__chip--ledger";
	private static final String NETWORK = ".app__chip--network";

	private ControlCenterRig rig;

	@BeforeTry
	public void serve() throws Exception {
		rig = new ControlCenterRig();
	}

	@AfterTry
	public void stop() throws Exception {
		rig.close();
	}

	private Screen continueWithTheWalletLeftBehind() throws Exception {
		rig.leaveWalletBehind();
		return Screen.open(rig).click("[hx-post=/action/import]").click("[hx-post=/action/import-found]")
			.click("[hx-post=/action/open-wallet]");
	}

	@Example
	public void shouldGoFromContinueToTheDashboardAndOpenThereNextTime() throws Exception {
		rig.hedgehog().address(rig.addresses().get(0), "480", entry("aa", 1, "1020", EntryKind.RECEIVED),
			entry("bb", 9, "-540", EntryKind.SENT)
		);

		final Screen screen = continueWithTheWalletLeftBehind();

		assertEquals("PREPARING", screen.find(LEDGER).text());
		assertEquals("480.00", settle(screen).find(".dashboard__total").text());
		assertEquals("LEDGER FROZEN · BLOCK 3,172,666 · SIGNED", screen.find(LEDGER).text());
		assertEquals("480.00", settle(Screen.open(rig)).find(".dashboard__total").text());
	}

	@Example
	public void shouldRedrawOnlyTheNetworkChipWhenItAsksAgain() throws Exception {
		final Screen screen = settle(continueWithTheWalletLeftBehind());

		assertTrue(screen.find(NETWORK).hasAttr("hidden"));
		assertEquals("load, every 10s", screen.find(NETWORK).attr("hx-trigger"));

		/* The chip asks as soon as the window puts it in place, which htmx plays out and this screen does not. */
		screen.trigger(NETWORK, Map.of());

		assertFalse(screen.find(NETWORK).hasAttr("hidden"));
		assertEquals("Disconnected", screen.find(NETWORK).text());
		assertEquals("every 10s", screen.find(NETWORK).attr("hx-trigger"));

		rig.hedgehog().pinged(2551150);
		screen.trigger(NETWORK, Map.of());

		assertEquals("Connected", screen.find(NETWORK).text());
		assertEquals("LEDGER FROZEN · BLOCK 3,172,666 · SIGNED", screen.find(LEDGER).text());
	}

	@Example
	public void shouldStartOverWhenTheRememberedCopyIsGone() throws Exception {
		settle(continueWithTheWalletLeftBehind());
		Files.delete(rig.chosen().remembered().orElseThrow());

		assertEquals("Welcome to Unigrid", Screen.open(rig).find("main > .card h1").text());
		assertTrue(rig.chosen().remembered().isEmpty());
	}

	@Example
	public void shouldFilterSearchAndPageThroughTheActivity() throws Exception {
		final AddressTransaction[] many = new AddressTransaction[130];

		for (int i = 0; i < many.length; i++) {
			many[i] = entry("t" + i, i, "1", i % 2 == 0 ? EntryKind.MINED : EntryKind.RECEIVED);
		}

		rig.hedgehog().address(rig.addresses().get(0), "130", many);

		final Screen screen = settle(continueWithTheWalletLeftBehind()).click(ACTIVITY);

		assertEquals(100, screen.document().select("#rows details").size());
		screen.click("#rows .ledger__more");
		assertEquals(130, screen.document().select("#rows details").size());
		assertTrue(screen.document().select(".ledger__more").isEmpty());

		screen.click(".filter[hx-vals*=REWARDS]");
		assertEquals("Rewards", screen.find(".filter--active").text());
		assertEquals(65, screen.document().select("#rows details").size());

		screen.trigger("input[name=q]", Map.of("q", "t12"));
		assertEquals(List.of("t128", "t126", "t124", "t122", "t120", "t12"),
			screen.document().select("#rows .ledger__txid").eachText()
		);
	}

	@Example
	public void shouldPageThroughTheFundedAddressesFiveAtATimeAndFilterThem() throws Exception {
		final List<String> fullestFirst = new ArrayList<>();

		for (int i = 0; i < 12; i++) {
			final String balance = String.valueOf((i + 1) * 10);
			final String address = rig.addresses().get(i);

			rig.hedgehog().address(address, balance, entry("t" + i, i, balance, EntryKind.RECEIVED));
			fullestFirst.addFirst(address);
		}

		final Screen screen = settle(continueWithTheWalletLeftBehind()).click(FUNDED);

		assertEquals(fullestFirst.subList(0, 5), screen.document().select(".funded__text").eachText());
		assertEquals("1–5 of 12", screen.find(".funded__range").text());
		assertTrue(screen.find(".funded__previous").hasAttr("disabled"));

		screen.click(".funded__next");
		assertEquals(fullestFirst.subList(5, 10), screen.document().select(".funded__text").eachText());
		assertEquals("6–10 of 12", screen.find(".funded__range").text());

		screen.click(".funded__next");
		assertEquals(fullestFirst.subList(10, 12), screen.document().select(".funded__text").eachText());
		assertTrue(screen.find(".funded__next").hasAttr("disabled"));

		screen.click(".funded__previous");
		assertEquals("6–10 of 12", screen.find(".funded__range").text());

		final String part = rig.addresses().get(3).substring(8, 16);

		screen.trigger(".funded__search input[name=fq]", Map.of("fq", part));
		assertEquals(List.of(rig.addresses().get(3)), screen.document().select(".funded__text").eachText());
		assertEquals("1–1 of 1", screen.find(".funded__range").text());
		assertTrue(screen.document().select(".funded__previous, .funded__next").isEmpty());

		screen.trigger(".funded__search input[name=fq]", Map.of("fq", "no such address"));
		assertEquals("No address matches", screen.find(".funded__none").text());

		screen.trigger(".funded__search input[name=fq]", Map.of("fq", ""));
		assertEquals("1–5 of 12", screen.find(".funded__range").text());
		assertTrue(screen.click(".funded__close").document().select(".funded").isEmpty());
		assertEquals("1–5 of 12", screen.click(FUNDED).find(".funded__range").text());
	}

	@Example
	public void shouldPageAndFilterEveryAddressOfTheWallet() throws Exception {
		final String funded = rig.addresses().get(3);
		final List<String> order = new ArrayList<>(rig.addresses());

		rig.hedgehog().address(funded, "60", entry("aa", 1, "60", EntryKind.RECEIVED));
		order.remove(funded);
		order.addFirst(funded);

		final Screen screen = settle(continueWithTheWalletLeftBehind()).click(ADDRESSES);

		assertEquals(order.subList(0, 25), screen.document().select(".addresses__text").eachText());
		assertEquals("1–25 of 106", screen.find(".addresses__range").text());
		assertEquals("Legacy · from the frozen chain", screen.find(".ledger__month").text());
		assertTrue(screen.find(".addresses__row").hasClass("addresses__row--funded"));
		assertTrue(screen.find(".addresses__previous").hasAttr("disabled"));
		assertEquals(List.of("106", "1", "0", "105"), screen.document().select(".summary__value").eachText());
		assertTrue(screen.find(".summary[hx-vals*=HISTORY]").hasAttr("disabled"));

		screen.click(".addresses__next");
		assertEquals(order.subList(25, 50), screen.document().select(".addresses__text").eachText());
		assertEquals("26–50 of 106", screen.find(".addresses__range").text());

		screen.trigger("input[name=aq]", Map.of("aq", funded));
		assertEquals(List.of(funded), screen.document().select(".addresses__text").eachText());
		assertEquals("1–1 of 1", screen.find(".addresses__range").text());
		assertTrue(screen.document().select(".addresses__pager").isEmpty());

		screen.trigger("input[name=aq]", Map.of("aq", "no such address"));
		assertEquals("No address matches your filter.", screen.find(".ledger__empty").text());

		screen.trigger("input[name=aq]", Map.of("aq", "H"));
		screen.click(".addresses__next");
		assertEquals("H", screen.find("input[name=aq]").val());
		assertEquals("26–50 of 106", screen.find(".addresses__range").text());

		screen.trigger("input[name=aq]", Map.of("aq", ""));

		for (int page = 0; page < 4; page++) {
			screen.click(".addresses__next");
		}

		assertEquals(order.subList(100, 106), screen.document().select(".addresses__text").eachText());
		assertEquals("101–106 of 106", screen.find(".addresses__range").text());
		assertTrue(screen.find(".addresses__next").hasAttr("disabled"));
	}

	@Example
	public void shouldGoFromAnAddressWithAHistoryToItsActivity() throws Exception {
		final String funded = rig.addresses().get(1);

		rig.hedgehog().address(funded, "7", entry("cc", 3, "7", EntryKind.RECEIVED));

		final Screen screen = settle(continueWithTheWalletLeftBehind()).click(ADDRESSES)
			.click(".addresses__activity");

		assertEquals("Activity", screen.find(".app__tab--active").text());
		assertEquals(funded, screen.find("input[name=q]").val());
		assertEquals(List.of("cc"), screen.document().select("#rows .ledger__txid").eachText());
	}

	@Example
	public void shouldGoFromAFundedAddressToItsActivityAndBackToTheWholeOfIt() throws Exception {
		final String funded = rig.addresses().get(1);

		rig.hedgehog().address(rig.addresses().get(0), "0", entry("aa", 1, "5", EntryKind.RECEIVED),
			entry("bb", 2, "-5", EntryKind.SENT)
		).address(funded, "7", entry("cc", 3, "7", EntryKind.RECEIVED));

		final Screen screen = settle(continueWithTheWalletLeftBehind()).click(FUNDED);

		assertEquals(List.of(funded), screen.document().select(".funded__text").eachText());
		assertTrue(screen.click(".funded__close").document().select(".funded").isEmpty());
		screen.click(FUNDED).click(".funded__activity");
		assertEquals(funded, screen.find("input[name=q]").val());
		assertEquals(List.of("cc"), screen.document().select("#rows .ledger__txid").eachText());

		screen.click("button.app__tab[hx-post=/action/dashboard]");
		assertTrue(screen.document().select(".funded").isEmpty());
		screen.click(".stat[hx-post=/action/activity]");
		assertEquals("", screen.find("input[name=q]").val());
		assertEquals(3, screen.document().select("#rows details").size());
	}

	@Example
	public void shouldEchoASearchSafelyAndMatchNothingWithIt() throws Exception {
		rig.hedgehog().address(rig.addresses().get(0), "1", entry("aa", 1, "1", EntryKind.RECEIVED));

		final Screen screen = settle(continueWithTheWalletLeftBehind()).click(ACTIVITY);

		screen.trigger("input[name=q]", Map.of("q", "<\""));
		assertEquals("No transactions match your filter.", screen.find("#rows .ledger__empty").text());

		final HttpResponse<String> redrawn = screen.client().submit("/action/activity", "filter=ALL");

		assertTrue(redrawn.body().contains("value=\"&lt;&quot;\""), redrawn.body());
	}

	@Example
	public void shouldFailOnAnUnsignedLedgerAndRecoverOnRetry() throws Exception {
		rig.hedgehog().unsigned();

		final Screen screen = settle(continueWithTheWalletLeftBehind());

		assertEquals("The ledger is not signed by the Unigrid Foundation",
			screen.find(".preparing__failure").text()
		);
		rig.hedgehog().signed();
		assertEquals("0.00",
			settle(screen.click("[hx-post=/action/wallet-retry]")).find(".dashboard__total").text()
		);
	}

	@Example
	public void shouldExportTheHistoryWhereTheHostSaid() throws Exception {
		rig.hedgehog().address(rig.addresses().get(0), "1", entry("aa", 1, "1", EntryKind.RECEIVED));

		final Screen screen = settle(continueWithTheWalletLeftBehind()).click(ACTIVITY);
		final Path file = rig.data().resolve("history.csv");

		screen.trigger("[data-save-file]", Map.of("path", file.toString()));
		assertEquals("Saved to " + file, screen.find("#export-note").text());
		assertEquals(2, Files.readAllLines(file).size());
	}

	@Example
	public void shouldDrawTheWalletAgainOnceTheMintsChange() throws Exception {
		final String funded = rig.addresses().get(0);

		rig.hedgehog().address(funded, "480", entry("aa", 1, "480", EntryKind.RECEIVED));

		final Screen screen = settle(continueWithTheWalletLeftBehind());

		assertEquals("480.00", screen.find(".dashboard__total").text());

		rig.hedgehog().address(funded, "1000", entry("aa", 1, "480", EntryKind.RECEIVED),
			entry("bb", 2, "520", EntryKind.RECEIVED)
		).mint(funded, 3200000, "520");

		for (int i = 0; i < 200 && screen.document().select(REFRESHED).isEmpty(); i++) {
			Thread.sleep(25);
			screen.trigger(REFRESH, Map.of());
		}

		screen.trigger(REFRESHED, Map.of());

		assertEquals("1,000.00", settle(screen).find(".dashboard__total").text());
	}

	@Example
	public void shouldKnowEveryActionTheWalletCanSend() throws Exception {
		rig.hedgehog().address(rig.addresses().get(0), "1", entry("aa", 1, "1", EntryKind.RECEIVED));

		final Screen screen = settle(continueWithTheWalletLeftBehind());
		final Set<String> sent = new HashSet<>();
		final Deque<Element> reached = new ArrayDeque<>(List.of(screen.document(),
			Jsoup.parseBodyFragment(screen.client().submit("/action/activity", "").body())
		));

		while (!reached.isEmpty()) {
			for (final Element control : reached.pop().select("[hx-post]")) {
				final String action = control.attr("hx-post");

				if (sent.add(action) && !action.equals("/action/choose-another")) {
					final HttpResponse<String> response = screen.client().submit(action, "");

					assertNotEquals(404, response.statusCode(), action);
					reached.push(Jsoup.parseBodyFragment(response.body()));
				}
			}
		}

		assertTrue(sent.containsAll(Set.of("/action/dashboard", "/action/activity", "/action/activity-rows",
			"/action/export-csv", "/action/wallet-refresh", "/action/network-status")), sent::toString
		);
		assertFalse(sent.isEmpty());
	}
}
