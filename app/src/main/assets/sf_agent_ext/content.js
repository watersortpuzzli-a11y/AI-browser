(function () {
  "use strict";
  if (window.__sfAgentBridgeLoaded) return;
  window.__sfAgentBridgeLoaded = true;

  var NATIVE_APP = "sessionflow_agent";
  var port = null;
  var closedByPage = false;

  function captureSnapshot() {
    try {
      document.querySelectorAll("[data-sf-idx]").forEach(function (n) {
        n.removeAttribute("data-sf-idx");
      });
      var nodes = document.querySelectorAll(
        'a[href], button, input, textarea, select, [role="button"]'
      );
      var elements = [];
      var idx = 1;
      for (var i = 0; i < nodes.length && idx <= 40; i++) {
        var el = nodes[i];
        var rect = el.getBoundingClientRect();
        if (rect.width < 12 || rect.height < 12) continue;
        var tag = (el.tagName || "").toLowerCase();
        var type = (el.getAttribute("type") || "").toLowerCase();
        var label = (
          el.innerText ||
          el.getAttribute("aria-label") ||
          el.getAttribute("placeholder") ||
          el.getAttribute("title") ||
          el.getAttribute("value") ||
          ""
        )
          .replace(/\s+/g, " ")
          .trim();
        var href = el.getAttribute("href") || "";
        if (!label && !href && tag !== "input" && tag !== "textarea") continue;
        el.setAttribute("data-sf-idx", String(idx));
        elements.push({
          index: idx,
          tag: tag,
          type: type,
          label: label.slice(0, 75),
          href: href && href.indexOf("https://") === 0 ? href.slice(0, 120) : "",
          isPassword: type === "password"
        });
        idx++;
      }
      var bodyText = (document.body ? document.body.innerText : "")
        .replace(/\s+/g, " ")
        .trim()
        .slice(0, 3500);
      return {
        url: location.href || "",
        title: document.title || "",
        visibleText: bodyText,
        elements: elements
      };
    } catch (e) {
      return {
        url: location.href || "",
        title: "",
        visibleText: "",
        elements: []
      };
    }
  }

  function clickElement(index) {
    var el = document.querySelector('[data-sf-idx="' + String(index) + '"]');
    if (!el) return "Element [" + index + "] not found on current page.";
    el.scrollIntoView({ behavior: "smooth", block: "center" });
    var prevOutline = el.style.outline;
    el.style.outline = "3px solid #0F5C6E";
    setTimeout(function () {
      el.style.outline = prevOutline;
    }, 900);
    el.click();
    var lbl = (
      el.innerText ||
      el.getAttribute("aria-label") ||
      el.tagName ||
      ""
    ).slice(0, 60);
    return "Clicked [" + index + "] " + lbl;
  }

  function typeIntoElement(index, text, submit) {
    var el = document.querySelector('[data-sf-idx="' + String(index) + '"]');
    if (!el) return "Input [" + index + "] not found.";
    if ((el.getAttribute("type") || "").toLowerCase() === "password") {
      return "Blocked: refused to auto-type into password field.";
    }
    el.scrollIntoView({ behavior: "smooth", block: "center" });
    el.focus();
    var proto =
      el.tagName === "TEXTAREA"
        ? window.HTMLTextAreaElement.prototype
        : window.HTMLInputElement.prototype;
    var setter = Object.getOwnPropertyDescriptor(proto, "value");
    if (setter && setter.set) {
      setter.set.call(el, String(text || ""));
    } else {
      el.value = String(text || "");
    }
    el.dispatchEvent(new Event("input", { bubbles: true }));
    el.dispatchEvent(new Event("change", { bubbles: true }));
    if (submit) {
      var form = el.closest("form");
      if (form) {
        if (form.requestSubmit) form.requestSubmit();
        else form.submit();
      } else {
        el.dispatchEvent(
          new KeyboardEvent("keydown", {
            key: "Enter",
            code: "Enter",
            keyCode: 13,
            which: 13,
            bubbles: true
          })
        );
        el.dispatchEvent(
          new KeyboardEvent("keyup", {
            key: "Enter",
            code: "Enter",
            keyCode: 13,
            which: 13,
            bubbles: true
          })
        );
      }
    }
    return (
      "Typed text into [" + index + "]" + (submit ? " and submitted." : ".")
    );
  }

  function scrollPage(direction) {
    var d = String(direction || "down").toLowerCase();
    if (d === "up") {
      window.scrollBy(0, -Math.round(window.innerHeight * 0.8));
      return "Scrolled up.";
    }
    if (d === "top") {
      window.scrollTo(0, 0);
      return "Scrolled to top.";
    }
    if (d === "bottom") {
      window.scrollTo(0, document.body ? document.body.scrollHeight : 0);
      return "Scrolled to bottom.";
    }
    window.scrollBy(0, Math.round(window.innerHeight * 0.8));
    return "Scrolled down.";
  }

  function extractLinks() {
    var anchors = document.querySelectorAll("a[href]");
    var out = [];
    var seen = {};
    for (var i = 0; i < anchors.length && out.length < 25; i++) {
      var href = anchors[i].href || "";
      if (!href || href.indexOf("https://") !== 0 || seen[href]) continue;
      var label = (
        anchors[i].innerText ||
        anchors[i].getAttribute("title") ||
        ""
      )
        .replace(/\s+/g, " ")
        .trim();
      if (!label) continue;
      seen[href] = true;
      out.push(label.slice(0, 60) + " — " + href.slice(0, 120));
    }
    return out;
  }

  function extractHandles() {
    var anchors = document.querySelectorAll("a[href]");
    var found = [];
    var seen = {};
    for (var i = 0; i < anchors.length && found.length < 150; i++) {
      var href = anchors[i].getAttribute("href") || "";
      var m = href.match(/\/@([a-zA-Z0-9._-]{2,40})/);
      if (m && m[1] && !seen[m[1].toLowerCase()]) {
        seen[m[1].toLowerCase()] = true;
        found.push("@" + m[1]);
      }
    }
    return found;
  }

  function handleCommand(msg) {
    if (!msg || typeof msg !== "object" || !port) return;
    var reqId = msg.reqId || "";
    var cmd = msg.cmd || "";
    var reply = { reqId: reqId, ok: true, result: null };
    try {
      if (cmd === "ping") {
        reply.result = { url: location.href || "", title: document.title || "" };
      } else if (cmd === "snapshot") {
        reply.result = captureSnapshot();
      } else if (cmd === "click") {
        reply.result = clickElement(Number(msg.index || -1));
      } else if (cmd === "type") {
        reply.result = typeIntoElement(
          Number(msg.index || -1),
          msg.text || "",
          Boolean(msg.submit)
        );
      } else if (cmd === "scroll") {
        reply.result = scrollPage(msg.direction || "down");
      } else if (cmd === "links") {
        reply.result = extractLinks();
      } else if (cmd === "handles") {
        reply.result = extractHandles();
      } else {
        reply.ok = false;
        reply.result = "Unknown command";
      }
    } catch (err) {
      reply.ok = false;
      reply.result = String(err && err.message ? err.message : err);
    }
    try {
      port.postMessage(reply);
    } catch (e) {
      // Ignore closed port errors
    }
  }

  var lastSentGoogleEmail = "";

  function detectGoogleAccount() {
    try {
      var host = (location.hostname || "").toLowerCase();
      if (host !== "accounts.google.com" && host !== "myaccount.google.com" && host !== "www.google.com") {
        return;
      }
      var email = "";
      var displayName = "";
      var emailEl = document.querySelector("[data-email], [data-identifier]");
      if (emailEl) {
        email = (emailEl.getAttribute("data-email") || emailEl.getAttribute("data-identifier") || "").trim();
      }
      if (!email) {
        var accBtn = document.querySelector('a[aria-label*="@gmail.com"], a[aria-label*="@"], div[aria-label*="@gmail.com"]');
        if (accBtn) {
          var lbl = accBtn.getAttribute("aria-label") || "";
          var m = lbl.match(/([A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,})/);
          if (m && m[1]) {
            email = m[1].trim();
            displayName = lbl.replace(email, "").replace(/Google Account:?/i, "").replace(/[():]/g, "").trim();
          }
        }
      }
      if (email && email !== lastSentGoogleEmail && port) {
        lastSentGoogleEmail = email;
        port.postMessage({
          type: "google_account",
          email: email,
          displayName: displayName
        });
      }
    } catch (e) {}
  }

  function connect() {
    if (closedByPage) return;
    try {
      port = browser.runtime.connectNative(NATIVE_APP);
      port.onMessage.addListener(handleCommand);
      port.onDisconnect.addListener(function () {
        port = null;
        if (!closedByPage) {
          setTimeout(connect, 800);
        }
      });
      port.postMessage({
        type: "ready",
        url: location.href || "",
        title: document.title || ""
      });
      detectGoogleAccount();
      setTimeout(detectGoogleAccount, 1800);
    } catch (e) {
      port = null;
    }
  }

  window.addEventListener("pagehide", function () {
    closedByPage = true;
    try {
      if (port) port.disconnect();
    } catch (e) {}
    port = null;
  });

  connect();
})();
