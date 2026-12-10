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

package org.unigrid.janus.ui.controller;

import jakarta.enterprise.inject.se.SeContainer;
import jakarta.enterprise.inject.se.SeContainerInitializer;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;
import org.unigrid.janus.core.ChosenWallet;
import org.unigrid.janus.core.DataDirectory;
import org.unigrid.janus.core.WalletBackup;
import org.unigrid.janus.core.WalletChoice;
import org.unigrid.janus.core.hedgehog.AddressTransaction;
import org.unigrid.janus.core.hedgehog.EntryKind;
import org.unigrid.janus.core.hedgehog.HedgehogService;
import org.unigrid.janus.core.hedgehog.HedgehogStand;
import org.unigrid.janus.core.wallet.WalletLedger;
import org.unigrid.janus.ui.view.ActivityView;
import org.unigrid.janus.ui.view.AddressStanding;
import org.unigrid.janus.ui.view.AddressesBodyView;
import org.unigrid.janus.ui.view.AddressesView;
import org.unigrid.janus.ui.view.AppView;
import org.unigrid.janus.ui.view.DashboardView.FundedPage;
import org.unigrid.janus.ui.view.DashboardView.Holding;
import org.unigrid.janus.ui.view.DashboardView;
import org.unigrid.janus.ui.view.ExportNoteView;
import org.unigrid.janus.ui.view.ImportView;
import org.unigrid.janus.ui.view.NetworkView.Reach;
import org.unigrid.janus.ui.view.PreparingView;
import org.unigrid.janus.ui.view.RowView;
import org.unigrid.janus.ui.view.RowsView;
import org.unigrid.janus.ui.view.WelcomeView;
import org.unigrid.oriel.server.action.ActionExtension;
import org.unigrid.oriel.server.action.Actions;
import org.unigrid.oriel.server.action.Form;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class WalletControllerTest {
	private static final String FIXTURE = "/org/unigrid/janus/core/legacy/plain-wallet";

	private Path home;
	private HedgehogStand stand;
	private HedgehogService hedgehog;
	private WalletLedger ledger;
	private ChosenWallet chosen;
	private WalletChoice choice;
	private WalletController controller;
	private List<String> addresses;
	private final AtomicLong clock = new AtomicLong();

	@BeforeTry
	public void prepare() throws IOException {
		home = Files.createTempDirectory("janus");
		stand = HedgehogStand.start().signed();
		hedgehog = stand.service();
		ledger = new WalletLedger(stand.client(), ZoneOffset.UTC);
		chosen = new ChosenWallet(home.resolve("chosen"));
		choice = new WalletChoice(new WalletBackup(home.resolve("backups"), Clock.systemUTC()));
		controller = new WalletController(chosen, choice, hedgehog,
			ledger, new ImportController(new DataDirectory(home), choice), ZoneOffset.UTC, clock::get
		);

		try (InputStream in = getClass().getResourceAsStream(FIXTURE + ".addresses")) {
			addresses = new String(in.readAllBytes(), UTF_8).lines().toList();
		}
	}

	@AfterTry
	public void clean() throws IOException {
		ledger.stop();
		hedgehog.stop();
		stand.close();

		try (Stream<Path> paths = Files.walk(home)) {
			for (final Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
				Files.delete(path);
			}
		}
	}

	private void chooseTheFixture() throws IOException {
		final Path wallet = home.resolve("wallet.dat");

		try (InputStream in = getClass().getResourceAsStream(FIXTURE + ".dat")) {
			Files.copy(in, wallet);
		}

		choice.choose(wallet);
	}

	private static AddressTransaction entry(final String txid, final int minutes, final String amount,
		final EntryKind kind) {

		return new AddressTransaction(txid, Instant.parse("2019-01-01T00:00:00Z").plusSeconds(minutes * 60L),
			minutes, new BigDecimal(amount), kind
		);
	}

	private AppView settle(final AppView first) throws InterruptedException {
		AppView view = first;

		for (int i = 0; i < 200 && view.preparing(); i++) {
			Thread.sleep(25);
			view = controller.onPoll();
		}

		return view;
	}

	@Example
	public void shouldOpenOnWelcomeWithNothingRemembered() {
		assertInstanceOf(WelcomeView.class, controller.start());
	}

	@Example
	public void shouldRefuseToOpenAWalletThatWasNeverChosen() {
		assertThrows(IllegalStateException.class, () -> controller.onClickContinue());
	}

	@Example
	public void shouldRememberTheWalletAndShowItsDashboardOnceLoaded() throws Exception {
		chooseTheFixture();
		stand.address(addresses.get(0), "480", entry("aa", 1, "1020", EntryKind.RECEIVED),
			entry("bb", 40, "-540", EntryKind.SENT)
		);

		final AppView opened = controller.onClickContinue();

		assertTrue(opened.preparing());
		assertEquals(choice.backup(), chosen.remembered());

		final AppView loaded = settle(opened);
		final DashboardView dashboard = assertInstanceOf(DashboardView.class, loaded.screen());

		assertEquals("LEDGER FROZEN · BLOCK 3,172,666 · SIGNED", loaded.chip());
		assertEquals("480.00", dashboard.total());
		assertEquals("2", dashboard.transactions());
		assertEquals(List.of("bb", "aa"), dashboard.recent().stream().map(RowView::txid).toList());
		assertInstanceOf(AppView.class, controller.start());
	}

	@Example
	public void shouldNarrowTheActivityByKindAndSearch() throws Exception {
		chooseTheFixture();
		stand.address(addresses.get(0), "480", entry("aa", 1, "1020", EntryKind.RECEIVED),
			entry("bb", 40, "-540", EntryKind.SENT), entry("cc", 70, "5", EntryKind.STAKED)
		);
		settle(controller.onClickContinue());

		final ActivityView sent = assertInstanceOf(ActivityView.class,
			controller.onClickActivity(Form.parse("filter=SENT")).screen()
		);

		assertEquals(List.of("bb"), sent.rows().rows().stream().map(RowView::txid).toList());

		final RowsView searched = controller.onSearch(Form.parse("q=CC"));

		assertTrue(searched.rows().isEmpty());
		assertTrue(searched.filtered());
		assertEquals(List.of("cc"), assertInstanceOf(ActivityView.class,
			controller.onClickActivity(Form.parse("filter=ALL")).screen()
		).rows().rows().stream().map(RowView::txid).toList());
	}

	@Example
	public void shouldListTheFundedAddressesAndCloseThemOnTheWayToTheActivityOfOne() throws Exception {
		chooseTheFixture();
		stand.address(addresses.get(0), "60", entry("aa", 1, "60", EntryKind.RECEIVED))
			.address(addresses.get(1), "480", entry("bb", 2, "1020", EntryKind.RECEIVED),
				entry("cc", 40, "-540", EntryKind.SENT)
			);
		settle(controller.onClickContinue());

		final DashboardView listing = assertInstanceOf(DashboardView.class,
			controller.onClickDashboard(Form.parse("funded=true")).screen()
		);

		assertTrue(listing.listingFunded());
		assertEquals(List.of(new Holding(addresses.get(1), "480.00", "88.9%", "2", "Jan 2019"),
			new Holding(addresses.get(0), "60.00", "11.1%", "1", "Jan 2019")), listing.funded()
		);

		final ActivityView activity = assertInstanceOf(ActivityView.class,
			controller.onClickActivity(Form.parse("filter=ALL&q=" + addresses.get(0))).screen()
		);

		assertEquals(addresses.get(0), activity.query());
		assertEquals(List.of("aa"), activity.rows().rows().stream().map(RowView::txid).toList());
		assertFalse(assertInstanceOf(DashboardView.class, controller.onClickDashboard(Form.parse("")).screen())
			.listingFunded()
		);
		assertEquals("", assertInstanceOf(ActivityView.class,
			controller.onClickActivity(Form.parse("filter=ALL&q=")).screen()
		).query());
	}

	private DashboardView dashboardOf(final String form) {
		return assertInstanceOf(DashboardView.class, controller.onClickDashboard(Form.parse(form)).screen());
	}

	private List<String> shown(final DashboardView view) {
		return view.fundedPage().shown().stream().map(Holding::address).toList();
	}

	@Example
	public void shouldListTheFundedAddressesFiveAtATimeFullestFirstAndKeepToTheLastPage() throws Exception {
		chooseTheFixture();

		for (int i = 0; i < 12; i++) {
			final String balance = String.valueOf((i + 1) * 10);

			stand.address(addresses.get(i), balance, entry("t" + i, i, balance, EntryKind.RECEIVED));
		}

		settle(controller.onClickContinue());

		final List<String> fullestFirst = IntStream.rangeClosed(1, 12).map(n -> 12 - n).mapToObj(addresses::get)
			.toList();

		assertEquals(fullestFirst.subList(0, 5), shown(dashboardOf("funded=true")));
		assertEquals(fullestFirst.subList(5, 10), controller.onFundedPage(Form.parse("page=2")).fundedPage().shown()
			.stream().map(Holding::address).toList()
		);
		assertEquals(fullestFirst.subList(10, 12), controller.onFundedPage(Form.parse("page=3")).fundedPage().shown()
			.stream().map(Holding::address).toList()
		);
		assertEquals(3, controller.onFundedPage(Form.parse("page=99")).fundedPage().number());
		assertEquals(3, dashboardOf("funded=true").fundedPage().pages());
	}

	@Example
	public void shouldFilterTheFundedAddressesStartOverAtTheFirstPageAndForgetThemOnClosing() throws Exception {
		chooseTheFixture();

		for (int i = 0; i < 12; i++) {
			stand.address(addresses.get(i), "10", entry("t" + i, i, "10", EntryKind.RECEIVED));
		}

		settle(controller.onClickContinue());

		final String part = addresses.get(3).substring(8, 16);

		dashboardOf("funded=true");
		assertEquals(3, controller.onFundedPage(Form.parse("page=3")).fundedPage().number());

		final FundedPage filtered = controller.onFundedPage(Form.parse("fq=" + part)).fundedPage();

		assertEquals(List.of(addresses.get(3)), filtered.shown().stream().map(Holding::address).toList());
		assertEquals(1, filtered.number());
		assertEquals(part, filtered.query());
		assertEquals(1, controller.onFundedPage(Form.parse("page=1")).fundedPage().matches());
		assertEquals(1, controller.onFundedPage(Form.parse("fq=" + part.toLowerCase())).fundedPage().matches());
		assertEquals(12, controller.onFundedPage(Form.parse("fq=")).fundedPage().matches());

		dashboardOf("funded=false");
		assertEquals("", dashboardOf("funded=true").fundedPage().query());
		assertEquals(1, dashboardOf("funded=true").fundedPage().number());
	}

	@Example
	public void shouldHaveNoFundedAddressesToPageThroughBeforeTheWalletIsLoaded() {
		assertThrows(IllegalStateException.class, () -> controller.onFundedPage(Form.parse("page=2")));
	}

	private AddressesView addressesScreen(final String form) {
		return assertInstanceOf(AddressesView.class, controller.onClickAddresses(Form.parse(form)).screen());
	}

	@Example
	public void shouldListTheAddressesTwentyFiveAtATimeWithTheFundedOnesFirst() throws Exception {
		chooseTheFixture();
		stand.address(addresses.get(3), "60", entry("aa", 1, "60", EntryKind.RECEIVED))
			.address(addresses.get(0), "480", entry("bb", 2, "480", EntryKind.RECEIVED));
		settle(controller.onClickContinue());

		final AddressesView view = addressesScreen("");
		final List<AddressesView.Line> lines = view.body().lines();
		final int pages = (addresses.size() + AddressLines.SIZE - 1) / AddressLines.SIZE;

		assertEquals(AddressLines.SIZE, lines.size());
		assertEquals(List.of(addresses.get(0), addresses.get(3)),
			lines.stream().map(AddressesView.Line::address).limit(2).toList()
		);
		assertEquals("Legacy · from the frozen chain", lines.getFirst().heading());
		assertNull(lines.get(1).heading());
		assertEquals(pages, view.body().pager().pages());
		assertEquals(pages, controller.onAddressesPage(Form.parse("page=99")).pager().number());
	}

	@Example
	public void shouldStartOverAtTheFirstPageWhenTheAddressesAreNarrowed() throws Exception {
		chooseTheFixture();
		stand.address(addresses.get(3), "60", entry("aa", 1, "60", EntryKind.RECEIVED));
		settle(controller.onClickContinue());

		addressesScreen("");
		assertEquals(2, controller.onAddressesPage(Form.parse("page=2")).pager().number());
		assertEquals(1, addressesScreen("standing=FUNDED").body().pager().number());

		addressesScreen("standing=ALL");
		controller.onAddressesPage(Form.parse("page=2"));

		final AddressesBodyView searched = controller.onAddressesPage(Form.parse("aq=" + addresses.get(3)));

		assertEquals(1, searched.pager().number());
		assertTrue(searched.filtered());
		assertEquals(List.of(addresses.get(3)),
			searched.lines().stream().map(AddressesView.Line::address).toList()
		);
	}

	@Example
	public void shouldForgetTheNarrowingWhenAskedForAllOfTheAddresses() throws Exception {
		chooseTheFixture();
		stand.address(addresses.get(0), "60", entry("aa", 1, "60", EntryKind.RECEIVED));
		settle(controller.onClickContinue());
		addressesScreen("standing=FUNDED");

		final AddressesView all = addressesScreen("reset=true");

		assertFalse(all.body().filtered());
		assertEquals(25, all.body().lines().size());
	}

	/* The press that chose a standing may be abandoned for a page, which then has to say what the screen shows. */
	@Example
	public void shouldListWhatAPageSaysTheScreenIsNarrowedTo() throws Exception {
		chooseTheFixture();
		stand.address(addresses.get(0), "60", entry("aa", 1, "60", EntryKind.RECEIVED));
		settle(controller.onClickContinue());
		addressesScreen("standing=FUNDED");

		final AddressesBodyView shown = controller.onAddressesPage(Form.parse("standing=ALL&kind=ALL&page=2"));

		assertEquals(2, shown.pager().number());
		assertFalse(shown.filtered());
	}

	@Example
	public void shouldTakeWhatIsTypedAlongWithAPageOrAFigure() throws Exception {
		chooseTheFixture();
		settle(controller.onClickContinue());
		addressesScreen("");

		final AddressesBodyView paged = controller.onAddressesPage(Form.parse("aq=H&page=2"));

		assertEquals("H", addressesScreen("").query());
		assertEquals(2, paged.pager().number());
		assertEquals(2, controller.onAddressesPage(Form.parse("aq=H&page=2")).pager().number());
		assertEquals(addresses.get(3), addressesScreen("standing=ALL&aq=" + addresses.get(3)).query());
	}

	@Example
	public void shouldKeepTheNarrowingWhenTheTabIsLeftAndForgetItWhenAWalletIsOpened() throws Exception {
		chooseTheFixture();
		stand.address(addresses.get(0), "60", entry("aa", 1, "60", EntryKind.RECEIVED));
		settle(controller.onClickContinue());

		assertEquals(1, addressesScreen("standing=FUNDED").body().lines().size());
		controller.onClickDashboard(Form.parse(""));
		controller.onClickActivity(Form.parse("filter=ALL"));

		final AddressesView kept = addressesScreen("");

		assertTrue(kept.body().filtered());
		assertEquals(1, kept.body().lines().size());
		assertTrue(kept.standings().stream()
			.anyMatch(tally -> AddressStanding.FUNDED.vals().equals(tally.vals()) && tally.active())
		);

		settle(controller.open(choice.backup().orElseThrow()));
		assertFalse(addressesScreen("").body().filtered());
	}

	@Example
	public void shouldCloseTheFundedDialogWhenTheAddressesTabOpens() throws Exception {
		chooseTheFixture();
		stand.address(addresses.get(0), "60", entry("aa", 1, "60", EntryKind.RECEIVED));
		settle(controller.onClickContinue());

		assertTrue(dashboardOf("funded=true").listingFunded());
		addressesScreen("");
		assertFalse(dashboardOf("").listingFunded());
	}

	@Example
	public void shouldHaveNoAddressPageBeforeTheWalletIsLoaded() {
		assertThrows(IllegalStateException.class, () -> controller.onAddressesPage(Form.parse("page=2")));
	}

	@Example
	public void shouldListAnAddressAwaitingItsMintWithoutALastMonth() throws Exception {
		chooseTheFixture();
		stand.address(addresses.get(0), "25");
		settle(controller.onClickContinue());

		assertEquals(List.of(new Holding(addresses.get(0), "25.00", "100.0%", "0", "—")), assertInstanceOf(
			DashboardView.class, controller.onClickDashboard(Form.parse("funded=true")).screen()
		).funded());
	}

	@Example
	public void shouldHandTheLedgerOutAHundredAtATimeWithoutRepeatingAMonth() throws Exception {
		final AddressTransaction[] many = new AddressTransaction[250];

		for (int i = 0; i < many.length; i++) {
			many[i] = entry("t" + i, i, "1", EntryKind.MINED);
		}

		chooseTheFixture();
		stand.address(addresses.get(0), "250", many);
		settle(controller.onClickContinue());

		final RowsView first = controller.onSearch(Form.parse("q="));
		final RowsView second = controller.onClickMore(Form.parse("offset=100"));
		final RowsView third = controller.onClickMore(Form.parse("offset=200"));

		assertEquals(100, first.rows().size());
		assertEquals(200, second.nextOffset());
		assertNull(third.nextOffset());
		assertEquals(50, third.rows().size());
		assertTrue(second.continuation());
		assertEquals("January 2019", first.rows().get(0).heading());
		assertNull(second.rows().get(0).heading());
	}

	@Example
	public void shouldSayWhyItCouldNotLoadAndOfferRetry() throws Exception {
		stand.close();
		stand = HedgehogStand.start().unsigned();
		hedgehog.stop();
		hedgehog = stand.service();
		ledger.stop();
		ledger = new WalletLedger(stand.client(), ZoneOffset.UTC);
		controller = new WalletController(chosen, choice, hedgehog, ledger,
			new ImportController(new DataDirectory(home), choice), ZoneOffset.UTC, clock::get
		);
		chooseTheFixture();

		final AppView failed = settle(controller.onClickContinue());
		final PreparingView panel = assertInstanceOf(PreparingView.class, failed.screen());

		assertFalse(failed.preparing());
		assertEquals("The ledger is not signed by the Unigrid Foundation", panel.failure());

		stand.signed();
		assertInstanceOf(DashboardView.class, settle(controller.onClickRetry()).screen());
	}

	/* The only way out of a Hedgehog that died after it was ready is Retry, so Retry must start one again. */
	@Example
	public void shouldLookForHedgehogAgainOnRetryWhenTheOneInUseHasGone() throws Exception {
		chooseTheFixture();
		stand.address(addresses.get(0), "1", entry("aa", 1, "1", EntryKind.RECEIVED)).broken(addresses.get(0));

		final PreparingView stopped = assertInstanceOf(PreparingView.class,
			settle(controller.onClickContinue()).screen()
		);

		assertEquals("Hedgehog stopped answering", stopped.failure());

		stand.gone();

		final PreparingView retried = assertInstanceOf(PreparingView.class,
			settle(controller.onClickRetry()).screen()
		);

		assertEquals("This Janus knows no checksum of Hedgehog 0.0.8 for this platform", retried.failure());
	}

	@Example
	public void shouldMoveANewScreenInButNotARedrawnOne() throws Exception {
		chooseTheFixture();

		final AppView opened = controller.onClickContinue();

		assertTrue(opened.entering());
		settle(opened);
		assertFalse(controller.onPoll().entering());
		assertTrue(controller.onClickActivity(Form.parse("filter=ALL")).entering());
		assertFalse(controller.onClickActivity(Form.parse("filter=SENT")).entering());
		assertTrue(controller.onClickAddresses(Form.parse("")).entering());
		assertFalse(controller.onClickAddresses(Form.parse("")).entering());
		assertTrue(controller.onClickDashboard(Form.parse("")).entering());
		assertFalse(controller.onClickDashboard(Form.parse("funded=true")).entering());
		assertTrue(assertInstanceOf(AppView.class, controller.start()).entering());
	}

	@Example
	public void shouldForgetTheWalletWhenAnotherIsToBeChosen() throws Exception {
		chooseTheFixture();
		controller.onClickContinue();
		assertInstanceOf(ImportView.class, controller.onClickChooseAnother());
		assertTrue(chosen.remembered().isEmpty());
	}

	@Example
	public void shouldSaveTheWholeHistoryAsCsv() throws Exception {
		chooseTheFixture();
		stand.address(addresses.get(0), "1", entry("aa", 1, "1", EntryKind.RECEIVED));
		settle(controller.onClickContinue());

		final Path file = home.resolve("history.csv");
		final ExportNoteView note = controller.onExport(Form.parse("path=" + file));

		assertEquals("Saved to " + file, note.message());
		assertEquals(2, Files.readAllLines(file).size());
		assertTrue(controller.onExport(Form.parse("path=" + home.resolve("missing/dir/h.csv"))).failed());
	}

	/* What a page sends with its ask: the mark of the funds it is showing. */
	private boolean refresh(final String shown) {
		return controller.onRefresh(Form.parse("shown=" + shown)).changed();
	}

	@Example
	public void shouldAskForNoRefreshWithNoWalletChosen() {
		assertFalse(refresh("1"));
	}

	@Example
	public void shouldAskForNoRefreshOfAPageThatShowsNoFundsYet() throws Exception {
		chooseTheFixture();

		final AppView page = controller.onClickContinue();

		assertEquals("", page.shown());
		assertFalse(refresh(page.shown()));
		assertFalse(controller.onRefresh(Form.parse("")).changed());
	}

	private boolean awaitRefresh(final String shown) throws InterruptedException {
		final Instant deadline = Instant.now().plusSeconds(20);

		while (Instant.now().isBefore(deadline)) {
			Thread.sleep(25);

			if (refresh(shown)) {
				return true;
			}
		}

		return false;
	}

	private void mintToTheFirstAddress() {
		stand.address(addresses.get(0), "1000", entry("aa", 1, "480", EntryKind.RECEIVED),
			entry("bb", 2, "520", EntryKind.RECEIVED)
		).mint(addresses.get(0), 3200000, "520");
	}

	@Example
	public void shouldAskForAFreshScreenWhenTheMintsChangedAndNotOnceItIsDrawnAgain() throws Exception {
		chooseTheFixture();
		stand.address(addresses.get(0), "480", entry("aa", 1, "480", EntryKind.RECEIVED));

		final AppView page = settle(controller.onClickContinue());

		assertFalse(refresh(page.shown()));

		mintToTheFirstAddress();

		assertTrue(awaitRefresh(page.shown()));
		assertFalse(refresh(controller.onPoll().shown()));
	}

	@Example
	public void shouldTellEveryPageOfNewFundsAlsoAfterAnotherPageWasDrawnAgain() throws Exception {
		chooseTheFixture();
		stand.address(addresses.get(0), "480", entry("aa", 1, "480", EntryKind.RECEIVED));

		final AppView first = settle(controller.onClickContinue());
		final AppView second = controller.onPoll();

		mintToTheFirstAddress();

		assertTrue(awaitRefresh(first.shown()));
		controller.onPoll();

		assertTrue(refresh(second.shown()));
	}

	@Example
	public void shouldSayWhetherHedgehogReachesTheNetworkAndKeepItForTheWindow() throws Exception {
		chooseTheFixture();
		stand.peer(true);

		assertEquals(Reach.UNKNOWN, settle(controller.onClickContinue()).network().reach());
		assertEquals(Reach.CONNECTED, controller.onNetworkPoll().reach());
		assertEquals(Reach.CONNECTED, controller.onPoll().network().reach());

		stand.peer(false);

		assertEquals(Reach.DISCONNECTED, controller.onNetworkPoll().reach());
		assertEquals(Reach.DISCONNECTED, controller.onPoll().network().reach());
	}

	/* Hedgehog 0.0.9 keeps listing a node it lost, with the time of the last ping it answered. */
	@Example
	public void shouldCallTheNetworkLostOnceThePingHasStoodStillForTooLong() throws Exception {
		chooseTheFixture();
		stand.pinged(2551150);
		settle(controller.onClickContinue());

		assertEquals(Reach.CONNECTED, controller.onNetworkPoll().reach());

		clock.addAndGet(Duration.ofSeconds(71).toNanos());

		assertEquals(Reach.DISCONNECTED, controller.onNetworkPoll().reach());
		assertEquals(Reach.DISCONNECTED, controller.onPoll().network().reach());

		stand.pinged(2600000);

		assertEquals(Reach.CONNECTED, controller.onNetworkPoll().reach());
	}

	/* The chip drawn with the window asks at once; the one sent back as the answer waits its ten seconds. */
	@Example
	public void shouldAskAtOnceOnlyFromTheChipDrawnWithTheWindow() throws Exception {
		chooseTheFixture();

		assertTrue(settle(controller.onClickContinue()).network().inWindow());
		assertFalse(controller.onNetworkPoll().inWindow());
	}

	@Example
	public void shouldLeaveTheNetworkUnknownWithoutAskingWhileHedgehogIsNotReady() {
		stand.peer(true);

		assertEquals(Reach.UNKNOWN, controller.onNetworkPoll().reach());
		assertTrue(stand.requests().stream().noneMatch(request -> "/node".equals(request.getPath())));
	}

	@Example
	public void shouldForgetWhatHedgehogSaidOfTheNetworkOnceItIsNoLongerReady() throws Exception {
		chooseTheFixture();
		stand.peer(true);
		settle(controller.onClickContinue());

		assertEquals(Reach.CONNECTED, controller.onNetworkPoll().reach());

		stand.gone();

		assertEquals(Reach.UNKNOWN, controller.onClickRetry().network().reach());
		assertEquals(Reach.UNKNOWN, settle(controller.onPoll()).network().reach());
		assertEquals(Reach.UNKNOWN, controller.onNetworkPoll().reach());
	}

	@Example
	public void shouldBeFoundAndWiredByTheContainer() {
		try (SeContainer container = SeContainerInitializer.newInstance().initialize()) {
			final Actions actions = Actions.discovered(
				container.getBeanManager().getExtension(ActionExtension.class)
			);

			for (final String action : List.of("open-wallet", "wallet-status", "wallet-retry", "choose-another",
				"dashboard", "activity", "activity-rows", "activity-more", "export-csv", "addresses",
				"addresses-page", "network-status")) {
				assertTrue(actions.knows(action), action);
			}
		}
	}
}
