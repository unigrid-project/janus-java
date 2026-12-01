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

package org.unigrid.janus.e2e;

import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.assertions.LocatorAssertions;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.regex.Pattern;
import net.jqwik.api.Example;
import org.unigrid.janus.core.hedgehog.AddressTransaction;
import org.unigrid.janus.core.hedgehog.EntryKind;
import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** The Addresses tab used as a person would: paged, narrowed, copied and followed on into the activity. */
public class AddressesIT extends BrowserTest {
	private static final Page.WaitForSelectorOptions LOADED = new Page.WaitForSelectorOptions().setTimeout(15_000);
	private static final String ADDRESSES = "button.app__tab:has-text('Addresses')";
	private static final String ROWS = ".addresses__row";
	private static final String RANGE = ".addresses__range";

	private static AddressTransaction entry(final String txid, final int minutes, final String amount,
		final EntryKind kind) {

		return new AddressTransaction(txid, Instant.parse("2019-01-01T00:00:00Z").plusSeconds(minutes * 60L),
			minutes, new BigDecimal(amount), kind
		);
	}

	private void openTheWalletLeftBehind() throws Exception {
		rig().leaveWalletBehind();
		pickTheWalletLeftBehind();
		page().click("[hx-post='/action/open-wallet']");
		page().waitForSelector(".dashboard__total", LOADED);
	}

	private void openTheAddresses() throws Exception {
		openTheWalletLeftBehind();
		page().click(ADDRESSES);
		page().waitForSelector(RANGE, LOADED);
	}

	@Example
	public void shouldPageThroughTheAddressesWithoutLosingTheCursorInTheFilter() throws Exception {
		openTheAddresses();

		assertThat(page().locator(ROWS)).hasCount(25);
		assertThat(page().locator(RANGE)).hasText("1–25 of 106");

		page().click(".addresses__next");
		assertThat(page().locator(RANGE)).hasText("26–50 of 106");

		final Locator box = page().locator(".addresses__head input[name=aq]");
		final String address = rig().addresses().get(30);

		box.pressSequentially(address);

		assertThat(page().locator(ROWS)).hasCount(1);
		assertThat(box).hasValue(address);
		assertThat(box).isFocused();
	}

	@Example
	public void shouldKeepTheTypedFilterWhenAPageOrAFigureIsPressedAtOnce() throws Exception {
		openTheAddresses();

		final Locator box = page().locator(".addresses__head input[name=aq]");

		box.pressSequentially("H");
		page().click(".addresses__next");

		assertThat(page().locator(RANGE)).hasText("26–50 of 106");
		assertThat(box).hasValue("H");

		final String address = rig().addresses().get(30);

		box.fill("");
		box.pressSequentially(address);
		page().click(".summary:has-text('All addresses')");

		assertThat(page().locator(ROWS)).hasCount(1);
		assertThat(box).hasValue(address);
	}

	@Example
	public void shouldNarrowTheListToTheStandingPressed() throws Exception {
		final AddressTransaction in = entry("bb", 2, "5", EntryKind.RECEIVED);
		final AddressTransaction out = entry("cc", 3, "-5", EntryKind.SENT);

		rig().hedgehog().address(rig().addresses().get(0), "60", entry("aa", 1, "60", EntryKind.RECEIVED))
			.address(rig().addresses().get(1), "0", in, out);

		openTheAddresses();

		assertThat(page().locator(".summary__value")).hasText(new String[] {"106", "1", "1", "104"});

		page().click(".summary:has-text('Holding funds')");
		assertThat(page().locator(ROWS)).hasCount(1);
		assertThat(page().locator(".addresses__text")).hasText(rig().addresses().get(0));
		assertThat(page().locator(".summary--active .summary__label")).hasText("Holding funds");

		page().click(".summary:has-text('History only')");
		assertThat(page().locator(ROWS)).hasCount(1);
		assertThat(page().locator(".addresses__text")).hasText(rig().addresses().get(1));

		page().click(".summary:has-text('Never used')");
		assertThat(page().locator(RANGE)).hasText("1–25 of 104");

		page().click(".summary:has-text('All addresses')");
		assertThat(page().locator(ROWS)).hasCount(25);
	}

	@Example
	public void shouldPutAnAddressOnTheClipboardAndSaySo() throws Exception {
		openTheAddresses();
		page().context().grantPermissions(List.of("clipboard-read", "clipboard-write"));

		final String address = rig().addresses().get(0);
		final Locator copy = page().locator(".addresses__copy").first();

		copy.click();

		assertThat(copy).hasAttribute("data-copied", "");
		assertEquals(address, page().evaluate("() => navigator.clipboard.readText()"));
	}

	@Example
	public void shouldSearchTheActivityForTheAddressChosen() throws Exception {
		rig().hedgehog().address(rig().addresses().get(0), "60", entry("aa", 1, "60", EntryKind.RECEIVED));

		openTheAddresses();
		page().click(".addresses__activity");

		assertThat(page().locator("input[name=q]")).hasValue(rig().addresses().get(0));
		assertThat(page().locator("#rows details")).hasCount(1);
		assertThat(page().locator("#rows .ledger__txid")).hasText("aa");
	}

	/* Waits out the page's own look for new mints, which comes every thirty seconds. */
	@Example
	public void shouldShowAMintThatComesWhileTheWalletIsOpenAndCountItOnce() throws Exception {
		openTheAddresses();

		final String owed = rig().addresses().get(0);

		rig().hedgehog().address(owed, "25").mint(owed, 3_200_000, "25");

		assertThat(page().locator(".summary__value")).hasText(new String[] {"106", "1", "0", "105"},
			new LocatorAssertions.HasTextOptions().setTimeout(75_000)
		);
		assertThat(page().locator(".addresses__balance").first()).containsText("25");
		assertThat(page().locator(ADDRESSES)).hasClass(Pattern.compile(".*app__tab--active.*"));
	}

	@Example
	public void shouldOpenTheTabFromTheDashboard() throws Exception {
		openTheWalletLeftBehind();
		page().click(".dashboard__addresses-all");

		assertThat(page().locator(".addresses__head .screen__heading")).hasText("Addresses");
		assertThat(page().locator(ROWS)).hasCount(25);
		assertThat(page().locator(ADDRESSES)).hasClass(Pattern.compile(".*app__tab--active.*"));
	}
}
