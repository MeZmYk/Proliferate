// Proliferate: which host runs this page (R21 android). Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
// The Android app's WebView adds "Proliferate-Android/<version>" to its user agent, so this is known at once, before any
// request; GET /api/status also says "platform": "android" (shell.js checks that too). On Android, <html> gets the class
// "android": mobile.css hides what only makes sense on a PC (Open folder, the app's self-update, card downloads).
export const androidApp = /\bProliferate-Android\//.test(navigator.userAgent || '');

export function markPlatform(name, os) {
  if (name === 'android') document.documentElement.classList.add('android');
  if (os === 'mac') document.documentElement.classList.add('mac');   // 2026-12-20 Mac app: hints say "Mac", not "Windows"
}

if (androidApp) markPlatform('android');
