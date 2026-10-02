// jsdom has no top layer. Modal focus/inert/Escape behavior is tested in Chromium.
export function installDialogTestDouble() {
  HTMLDialogElement.prototype.showModal = function () { this.setAttribute('open', '') }
  HTMLDialogElement.prototype.close = function () { this.removeAttribute('open') }
}
