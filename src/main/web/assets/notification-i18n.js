(function (global) {
  "use strict";

  const storageKey = "textus.locale";
  const japanese = new Map([
    ["Notifications", "通知"],
    ["Notifications addressed to your account.", "あなた宛ての通知です。"],
    ["Sign in to view notifications addressed to your account.", "あなた宛ての通知を表示するにはログインしてください。"],
    ["Sign in", "ログイン"],
    ["View", "表示"],
    ["Unread", "未読"],
    ["All", "すべて"],
    ["Bulk action", "一括操作"],
    ["Mark all read", "すべて既読にする"],
    ["No unread notifications", "未読通知はありません"],
    ["Notification preferences", "通知設定"],
    ["No notifications", "通知はありません"],
    ["Open", "開く"],
    ["Back to notifications", "通知一覧に戻る"],
    ["Body", "本文"],
    ["Channel", "チャンネル"],
    ["Status", "状態"],
    ["Created", "作成日時"],
    ["Read", "既読日時"],
    ["Dismissed", "非表示日時"],
    ["Action", "関連画面"],
    ["Open action", "関連画面を開く"],
    ["Dismiss", "非表示にする"],
    ["Retry", "再試行"],
    ["Notification service is unavailable.", "通知サービスを利用できません。"],
    ["Unable to load notifications.", "通知を読み込めません。"],
    ["Unable to update notification state.", "通知状態を更新できません。"],
    ["Notification preferences are unavailable.", "通知設定を利用できません。"]
  ]);

  function localeOf() {
    const requested = new URLSearchParams(global.location.search).get("lang");
    if (requested === "ja" || requested === "en") {
      storeLocale(requested);
      return requested;
    }
    const stored = readLocale();
    if (stored === "ja" || stored === "en") {
      return stored;
    }
    const languages = Array.isArray(global.navigator.languages)
      ? global.navigator.languages
      : [global.navigator.language];
    return languages.some((value) => String(value || "").toLowerCase().startsWith("ja")) ? "ja" : "en";
  }

  function readLocale() {
    try {
      return global.localStorage.getItem(storageKey) || "";
    } catch (_) {
      return "";
    }
  }

  function storeLocale(locale) {
    try {
      global.localStorage.setItem(storageKey, locale);
    } catch (_) {
      // Browser storage can be unavailable in private and test contexts.
    }
  }

  function translated(value) {
    const direct = japanese.get(value);
    if (direct) {
      return direct;
    }
    return value
      .replace(/^(\d+) notifications$/, "$1件の通知")
      .replace(/^Request failed \((\d+)\)\.$/, "処理に失敗しました（$1）。");
  }

  function translateTextNode(node) {
    const parent = node.parentElement;
    if (!parent || ["SCRIPT", "STYLE", "TEXTAREA"].includes(parent.tagName)) {
      return;
    }
    const source = node.nodeValue || "";
    const text = source.trim();
    if (!text) {
      return;
    }
    const result = translated(text);
    if (result !== text) {
      node.nodeValue = source.replace(text, result);
    }
  }

  function translateTree(root) {
    if (root.nodeType === 3) {
      translateTextNode(root);
      return;
    }
    const walker = global.document.createTreeWalker(root, global.NodeFilter.SHOW_TEXT);
    while (walker.nextNode()) {
      translateTextNode(walker.currentNode);
    }
  }

  function localeHref(locale) {
    const url = new URL(global.location.href);
    url.searchParams.set("lang", locale);
    return url.pathname + url.search + url.hash;
  }

  function installLocaleSwitch(locale) {
    if (global.document.querySelector("[data-textus-locale-switch]")) {
      return;
    }
    const switcher = global.document.createElement("nav");
    switcher.className = "position-fixed top-0 end-0 m-3 btn-group btn-group-sm";
    switcher.setAttribute("aria-label", locale === "ja" ? "表示言語" : "Display language");
    switcher.dataset.textusLocaleSwitch = "true";
    switcher.innerHTML = ["ja", "en"].map((value) =>
      '<a class="btn ' + (value === locale ? "btn-primary" : "btn-outline-secondary") + '" href="' +
      localeHref(value) + '">' + (value === "ja" ? "日本語" : "English") + "</a>"
    ).join("");
    global.document.body.appendChild(switcher);
  }

  function apply() {
    const locale = localeOf();
    global.document.documentElement.lang = locale;
    installLocaleSwitch(locale);
    if (locale !== "ja") {
      return;
    }
    global.document.title = translated(global.document.title);
    translateTree(global.document.body);
    const observer = new MutationObserver((mutations) => {
      mutations.forEach((mutation) => mutation.addedNodes.forEach(translateTree));
    });
    observer.observe(global.document.body, { childList: true, subtree: true });
  }

  const api = { localeOf, translated };
  if (typeof module !== "undefined" && module.exports) {
    module.exports = api;
  }
  if (global.document) {
    if (global.document.readyState === "loading") {
      global.document.addEventListener("DOMContentLoaded", apply, { once: true });
    } else {
      apply();
    }
  }
})(typeof window !== "undefined" ? window : globalThis);
