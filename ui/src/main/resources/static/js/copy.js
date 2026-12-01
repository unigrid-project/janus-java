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

/* An address is long and forgives no slip, so a press puts the whole of it on the clipboard. The listener sits on
   the document because the list is swapped a page at a time. The page is served from this computer, which
   Chromium takes for a secure origin, so the clipboard may be written on a press; where the window still refuses,
   the address is copied the old way, from a field made for the purpose. */
const COPIED_MILLIS = 1400;

/* A second press starts the tick afresh rather than let the first one end it early. */
const ticks = new WeakMap();

const copyByCommand = (text) => {
	const field = document.createElement("textarea");

	field.value = text;
	field.readOnly = true;
	field.style.position = "fixed";
	field.style.opacity = "0";
	document.body.append(field);
	field.select();

	try {
		return document.execCommand("copy");
	} finally {
		field.remove();
	}
};

const copy = async (text) => {
	try {
		await navigator.clipboard.writeText(text);
		return true;
	} catch {
		return copyByCommand(text);
	}
};

document.addEventListener("click", async (event) => {
	const button = event.target.closest("[data-copy]");

	if (button && await copy(button.dataset.copy)) {
		button.dataset.copied = "";
		clearTimeout(ticks.get(button));
		ticks.set(button, setTimeout(() => delete button.dataset.copied, COPIED_MILLIS));
	}
});
