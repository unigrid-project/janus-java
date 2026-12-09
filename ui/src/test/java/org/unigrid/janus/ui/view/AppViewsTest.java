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
import org.unigrid.janus.ui.view.AppView.Tab;
import org.unigrid.janus.ui.view.NetworkView.Reach;
import org.unigrid.janus.ui.view.PreparingView.Step;
import org.unigrid.janus.ui.view.PreparingView.Step.State;
import org.unigrid.oriel.server.template.Templates;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class AppViewsTest {
	private static final List<Step> STARTING = List.of(new Step("Starting Hedgehog", State.ACTIVE),
		new Step("Downloading the legacy ledger (~314 MB)", State.PENDING),
		new Step("Reading wallet history", State.PENDING)
	);
	private static final NetworkView OFFLINE = new NetworkView(Reach.DISCONNECTED, true);

	private final Templates templates = new Templates(false);

	private Document render(final AppView view) {
		return Jsoup.parseBodyFragment(templates.render(view));
	}

	@Example
	public void shouldPollWhilePreparingAndHoldTheTabsBack() {
		final Document html = render(new AppView(Tab.DASHBOARD, "PREPARING", OFFLINE, true, false,
			new PreparingView(STARTING, null, false)
		));

		assertEquals("/action/wallet-status", html.selectFirst("#app").attr("hx-post"));
		assertEquals("every 2s", html.selectFirst("#app").attr("hx-trigger"));
		assertTrue(html.selectFirst("[hx-post=/action/dashboard]").hasAttr("disabled"));
		assertEquals("PREPARING", html.selectFirst(".app__chip--ledger").text());
		assertEquals(List.of("active", "pending", "pending"), html.select(".preparing__step").stream()
			.map(step -> step.className().replace("preparing__step preparing__step--", "")).toList()
		);
		assertTrue(html.select("[hx-post=/action/wallet-retry]").isEmpty());
	}

	@Example
	public void shouldShowHowFarADownloadHasGotOnlyWhileItIsUnderWay() {
		final Document html = render(new AppView(Tab.DASHBOARD, "PREPARING", OFFLINE, true, false,
			new PreparingView(List.of(new Step("Downloading Hedgehog (~90 MB)", State.ACTIVE, 42),
				new Step("Starting Hedgehog", State.PENDING),
				new Step("Downloading the legacy ledger (~314 MB)", State.DONE, 100)
			), null, false)
		));

		assertEquals(List.of("42 %"), html.select(".preparing__percent").eachText());
	}

	@Example
	public void shouldShowNoPercentageWhenTheSizeOfADownloadIsUnknown() {
		final Document html = render(new AppView(Tab.DASHBOARD, "PREPARING", OFFLINE, true, false,
			new PreparingView(List.of(new Step("Downloading Hedgehog (~90 MB)", State.ACTIVE)), null, false)
		));

		assertTrue(html.select(".preparing__percent").isEmpty());
	}

	@Example
	public void shouldStopPollingOnceThereIsSomethingToShow() {
		final Document html = render(new AppView(Tab.ACTIVITY, "LEDGER FROZEN", OFFLINE, false, false,
			new PreparingView(STARTING, "Hedgehog is not installed on this computer", false)
		));

		assertFalse(html.selectFirst("#app").hasAttr("hx-trigger"));
		assertFalse(html.selectFirst("#app").hasAttr("hx-post"));
		assertEquals("this", html.selectFirst("#app").attr("hx-target"));
		assertTrue(html.selectFirst("[hx-post=/action/activity]").hasClass("app__tab--active"));
		assertFalse(html.selectFirst("[hx-post=/action/activity]").hasAttr("disabled"));
	}

	@Example
	public void shouldOpenTheAddressesTabAndHoldItBackWhilePreparing() {
		final Document active = render(new AppView(Tab.ADDRESSES, "LEDGER FROZEN", OFFLINE, false, false,
			new PreparingView(STARTING, null, false)
		));
		final Document preparing = render(new AppView(Tab.ADDRESSES, "PREPARING", OFFLINE, true, false,
			new PreparingView(STARTING, null, false)
		));

		assertTrue(active.selectFirst("[hx-post=/action/addresses]").hasClass("app__tab--active"));
		assertFalse(active.selectFirst("[hx-post=/action/addresses]").hasAttr("disabled"));
		assertTrue(preparing.selectFirst("[hx-post=/action/addresses]").hasAttr("disabled"));
	}

	@Example
	public void shouldOfferARetryAndAnotherWalletOnlyWhenTheWalletWasTheProblem() {
		final Document retryOnly = render(new AppView(Tab.DASHBOARD, "PREPARING", OFFLINE, false, false,
			new PreparingView(STARTING, "Hedgehog stopped answering", false)
		));
		final Document both = render(new AppView(Tab.DASHBOARD, "PREPARING", OFFLINE, false, false,
			new PreparingView(STARTING, "wallet.dat is not a wallet.dat Janus can read", true)
		));

		assertEquals("Hedgehog stopped answering", retryOnly.selectFirst(".preparing__failure").text());
		assertEquals(1, retryOnly.select("[hx-post=/action/wallet-retry]").size());
		assertTrue(retryOnly.select("[hx-post=/action/choose-another]").isEmpty());
		assertEquals(1, both.select("[hx-post=/action/choose-another]").size());
	}

	@Example
	public void shouldShowTheLaterTabsWithoutLettingThemBeUsed() {
		final Document html = render(new AppView(Tab.DASHBOARD, "LEDGER FROZEN", OFFLINE, false, false,
			new PreparingView(STARTING, null, false)
		));

		assertEquals(List.of("Gridnodes", "Domains", "Proxy", "Settings"),
			html.select(".app__tab[aria-disabled=true]").eachText()
		);
		assertTrue(html.select(".app__tab[aria-disabled=true][hx-post]").isEmpty());
	}

	@Example
	public void shouldSayInTheTopBarWhetherTheNetworkIsReached() {
		final PreparingView panel = new PreparingView(STARTING, null, false);
		final Element online = render(new AppView(Tab.DASHBOARD, "LEDGER FROZEN",
			new NetworkView(Reach.CONNECTED, true), false, false, panel
		)).selectFirst(".app__chips > .app__chip--network");
		final Element offline = render(new AppView(Tab.DASHBOARD, "LEDGER FROZEN", OFFLINE, false, false, panel))
			.selectFirst(".app__chips > .app__chip--network");

		assertEquals("Connected", online.text());
		assertEquals("Connected", online.attr("title"));
		assertFalse(online.hasClass("app__chip--offline"));
		assertFalse(online.hasAttr("hidden"));
		assertEquals("Disconnected", offline.text());
		assertEquals("Disconnected", offline.attr("title"));
		assertTrue(offline.hasClass("app__chip--offline"));
		assertFalse(offline.hasAttr("hidden"));
		assertEquals("status", offline.attr("role"));
	}

	/* Before a ready Hedgehog has said, the chip says nothing at all, not even that the network is not reached. */
	@Example
	public void shouldShowNothingOfTheNetworkUntilItIsKnown() {
		final Element chip = render(new AppView(Tab.DASHBOARD, "PREPARING", new NetworkView(Reach.UNKNOWN, true),
			true, false, new PreparingView(STARTING, null, false)
		)).selectFirst(".app__chips > .app__chip--network");

		assertTrue(chip.hasAttr("hidden"));
		assertEquals("", chip.text());
		assertFalse(chip.hasAttr("title"));
		assertFalse(chip.hasClass("app__chip--offline"));
		assertTrue(chip.select(".app__dot").isEmpty());
	}

	/*
	 * The chip asks for itself alone, never for the window it sits in, which would otherwise be its target. Drawn
	 * with the window it asks at once, since the window is drawn again more often than every ten seconds; drawn
	 * as its own answer it must not, or it would ask again the moment it is in place, and so on without end.
	 */
	@Example
	public void shouldAskForTheNetworkAgainEveryTenSecondsInPlace() {
		for (final Reach reach : Reach.values()) {
			final Element alone = chip(new NetworkView(reach, false));
			final Element drawn = chip(new NetworkView(reach, true));

			for (final Element chip : List.of(alone, drawn)) {
				assertTrue(chip.hasClass("app__chip--network"), reach::name);
				assertEquals("/action/network-status", chip.attr("hx-post"), reach::name);
				assertEquals("this", chip.attr("hx-target"), reach::name);
				assertEquals("outerHTML", chip.attr("hx-swap"), reach::name);
				assertEquals(reach == Reach.UNKNOWN, chip.hasAttr("hidden"), reach::name);
			}

			assertEquals("every 10s", alone.attr("hx-trigger"), reach::name);
			assertEquals("load, every 10s", drawn.attr("hx-trigger"), reach::name);
		}
	}

	private Element chip(final NetworkView view) {
		return Jsoup.parseBodyFragment(templates.render(view)).body().child(0);
	}

	/* The window is redrawn whole on every poll and every filter, and only a new screen should move in. */
	@Example
	public void shouldMoveInOnlyWhenEntering() {
		final PreparingView panel = new PreparingView(STARTING, null, false);

		assertTrue(render(new AppView(Tab.DASHBOARD, "PREPARING", OFFLINE, true, true, panel)).selectFirst("#app")
			.hasClass("app--entering"));
		assertFalse(render(new AppView(Tab.DASHBOARD, "PREPARING", OFFLINE, true, false, panel)).selectFirst("#app")
			.hasClass("app--entering"));
	}
}
