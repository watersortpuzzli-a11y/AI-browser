(function () {
  "use strict";
  if (window.__sfAgentBridgeLoaded) return;
  window.__sfAgentBridgeLoaded = true;

  var NATIVE_APP = "sessionflow_agent";
  var port = null;
  var closedByPage = false;

  function showAiPulse(xPx, yPx, label) {
    try {
      var existing = document.getElementById("__sf_ai_pulse");
      if (existing && existing.parentNode) existing.parentNode.removeChild(existing);
      var ring = document.createElement("div");
      ring.id = "__sf_ai_pulse";
      ring.style.cssText =
        "position:fixed;z-index:2147483647;pointer-events:none;left:" +
        Math.round(xPx - 22) +
        "px;top:" +
        Math.round(yPx - 22) +
        "px;width:44px;height:44px;border-radius:50%;border:3px solid #22D3EE;background:rgba(34,211,238,0.22);box-shadow:0 0 18px rgba(34,211,238,0.65);transition:transform 0.55s ease,opacity 0.55s ease;";
      if (label) {
        var tag = document.createElement("div");
        tag.textContent = String(label).slice(0, 28);
        tag.style.cssText =
          "position:absolute;left:50%;top:-26px;transform:translateX(-50%);white-space:nowrap;background:#0F172A;color:#E2E8F0;font:600 11px/1.2 sans-serif;padding:3px 8px;border-radius:999px;border:1px solid rgba(34,211,238,0.5);";
        ring.appendChild(tag);
      }
      document.documentElement.appendChild(ring);
      requestAnimationFrame(function () {
        ring.style.transform = "scale(1.45)";
        ring.style.opacity = "0";
      });
      setTimeout(function () {
        if (ring && ring.parentNode) ring.parentNode.removeChild(ring);
      }, 650);
    } catch (e) {}
  }

  function captureSnapshot() {
    try {
      document.querySelectorAll("[data-sf-idx]").forEach(function (n) {
        n.removeAttribute("data-sf-idx");
      });
      var vw = Math.max(window.innerWidth || 1, 1);
      var vh = Math.max(window.innerHeight || 1, 1);
      var nodes = document.querySelectorAll(
        'a[href], button, input, textarea, select, [role="button"], [contenteditable="true"]'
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
        var cx = Math.max(0, Math.min(1000, Math.round(((rect.left + rect.width / 2) / vw) * 1000)));
        var cy = Math.max(0, Math.min(1000, Math.round(((rect.top + rect.height / 2) / vh) * 1000)));
        elements.push({
          index: idx,
          tag: tag,
          type: type,
          label: label.slice(0, 75),
          href: href && href.indexOf("https://") === 0 ? href.slice(0, 120) : "",
          isPassword: type === "password",
          xPct: cx,
          yPct: cy
        });
        idx++;
      }
      var bodyText = (document.body ? document.body.innerText : "")
        .replace(/\s+/g, " ")
        .trim()
        .slice(0, 3200);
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
    var rect = el.getBoundingClientRect();
    showAiPulse(rect.left + rect.width / 2, rect.top + rect.height / 2, "Click");
    var prevOutline = el.style.outline;
    el.style.outline = "3px solid #22D3EE";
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

  function clickAtCoordinates(xPct, yPct) {
    var vw = Math.max(window.innerWidth || 1, 1);
    var vh = Math.max(window.innerHeight || 1, 1);
    var px = Math.max(1, Math.min(vw - 1, Math.round((Number(xPct) / 1000) * vw)));
    var py = Math.max(1, Math.min(vh - 1, Math.round((Number(yPct) / 1000) * vh)));
    showAiPulse(px, py, "Tap");
    var el = document.elementFromPoint(px, py);
    if (!el) return "No interactive target at (" + xPct + ", " + yPct + ").";
    if ((el.getAttribute && (el.getAttribute("type") || "").toLowerCase() === "password")) {
      return "Password field detected at (" + xPct + ", " + yPct + "). Pausing for manual entry.";
    }
    try {
      el.dispatchEvent(new MouseEvent("mousedown", { bubbles: true, cancelable: true, clientX: px, clientY: py }));
      el.dispatchEvent(new MouseEvent("mouseup", { bubbles: true, cancelable: true, clientX: px, clientY: py }));
      if (el.click) el.click();
      if (el.focus) el.focus();
    } catch (e) {}
    var lbl = (el.innerText || el.getAttribute("aria-label") || el.tagName || "element").replace(/\s+/g, " ").trim().slice(0, 50);
    return "Tapped (" + xPct + ", " + yPct + ") on " + lbl;
  }

  function setNativeInputValue(el, val) {
    if (el.isContentEditable) {
      el.textContent = val;
      return;
    }
    var proto =
      el.tagName === "TEXTAREA"
        ? window.HTMLTextAreaElement.prototype
        : window.HTMLInputElement.prototype;
    var setter = Object.getOwnPropertyDescriptor(proto, "value");
    if (setter && setter.set) {
      setter.set.call(el, val);
    } else {
      el.value = val;
    }
  }

  function typeIntoElement(index, text, submit, doneCallback) {
    var el = document.querySelector('[data-sf-idx="' + String(index) + '"]');
    if (!el) {
      doneCallback("Input [" + index + "] not found.");
      return;
    }
    if ((el.getAttribute("type") || "").toLowerCase() === "password") {
      doneCallback("Blocked: refused to auto-type into password field.");
      return;
    }
    el.scrollIntoView({ behavior: "smooth", block: "center" });
    el.focus();
    var rect = el.getBoundingClientRect();
    showAiPulse(rect.left + rect.width / 2, rect.top + rect.height / 2, "Typing...");
    var prevOutline = el.style.outline;
    el.style.outline = "2px solid #22D3EE";

    var full = String(text || "");
    var stepSize = full.length > 36 ? Math.ceil(full.length / 24) : 1;
    var pos = 0;

    function finishTyping() {
      el.style.outline = prevOutline;
      el.dispatchEvent(new Event("change", { bubbles: true }));
      if (submit) {
        var form = el.closest("form");
        if (form) {
          if (form.requestSubmit) form.requestSubmit();
          else form.submit();
        } else {
          dispatchKeyEventOn(el, "Enter");
        }
      }
      doneCallback("Typed text into [" + index + "]" + (submit ? " and submitted." : "."));
    }

    function tick() {
      pos = Math.min(full.length, pos + stepSize);
      setNativeInputValue(el, full.slice(0, pos));
      el.dispatchEvent(new Event("input", { bubbles: true }));
      if (pos < full.length) {
        setTimeout(tick, 20);
      } else {
        finishTyping();
      }
    }

    if (full.length === 0) {
      setNativeInputValue(el, "");
      el.dispatchEvent(new Event("input", { bubbles: true }));
      finishTyping();
    } else {
      tick();
    }
  }

  function dispatchKeyEventOn(target, keyName) {
    var map = {
      Enter: { key: "Enter", code: "Enter", keyCode: 13 },
      Tab: { key: "Tab", code: "Tab", keyCode: 9 },
      Escape: { key: "Escape", code: "Escape", keyCode: 27 },
      Backspace: { key: "Backspace", code: "Backspace", keyCode: 8 },
      ArrowDown: { key: "ArrowDown", code: "ArrowDown", keyCode: 40 },
      ArrowUp: { key: "ArrowUp", code: "ArrowUp", keyCode: 38 }
    };
    var spec = map[keyName] || { key: keyName, code: keyName, keyCode: 0 };
    var opts = {
      key: spec.key,
      code: spec.code,
      keyCode: spec.keyCode,
      which: spec.keyCode,
      bubbles: true,
      cancelable: true
    };
    target.dispatchEvent(new KeyboardEvent("keydown", opts));
    target.dispatchEvent(new KeyboardEvent("keypress", opts));
    target.dispatchEvent(new KeyboardEvent("keyup", opts));
  }

  function pressKey(keyName) {
    var target = document.activeElement || document.body || document.documentElement;
    if (!target) return "No active element for key " + keyName;
    if (keyName === "Enter") {
      var form = target.closest ? target.closest("form") : null;
      if (form) {
        if (form.requestSubmit) form.requestSubmit();
        else form.submit();
        return "Pressed Enter (submitted form).";
      }
    }
    dispatchKeyEventOn(target, keyName);
    return "Pressed key " + keyName;
  }

  function findInPage(query) {
    var q = String(query || "").trim();
    if (!q) return "Empty search query.";
    var found = false;
    try {
      found = window.find(q, false, false, true, false, true, false);
    } catch (e) {}
    return found ? 'Found "' + q + '" on page.' : 'No match for "' + q + '".';
  }

  function setVisualModes(readerMode, forceDark) {
    try {
      var readerId = "__sf_reader_css";
      var oldReader = document.getElementById(readerId);
      if (readerMode) {
        if (!oldReader) {
          var st = document.createElement("style");
          st.id = readerId;
          st.textContent =
            "aside,[class*='sidebar'],[class*='banner'],[class*='cookie'],[id*='cookie'],[class*='ad-'],[id*='ad-'],iframe[src*='ads']{display:none!important;} body{max-width:740px!important;margin:0 auto!important;padding:16px!important;line-height:1.68!important;font-size:17px!important;}";
          document.head.appendChild(st);
        }
      } else if (oldReader && oldReader.parentNode) {
        oldReader.parentNode.removeChild(oldReader);
      }

      var darkId = "__sf_force_dark_css";
      var oldDark = document.getElementById(darkId);
      if (forceDark) {
        if (!oldDark) {
          var dk = document.createElement("style");
          dk.id = darkId;
          dk.textContent =
            "html{filter:invert(0.9) hue-rotate(180deg)!important;background:#111!important;} img,video,picture,canvas,svg{filter:invert(1) hue-rotate(180deg)!important;}";
          document.head.appendChild(dk);
        }
      } else if (oldDark && oldDark.parentNode) {
        oldDark.parentNode.removeChild(oldDark);
      }
    } catch (e) {}
    return "Updated visual modes";
  }

  function scrollPage(direction) {
    var d = String(direction || "down").toLowerCase();
    if (d === "up") {
      window.scrollBy({ top: -Math.round(window.innerHeight * 0.8), behavior: "smooth" });
      return "Scrolled up.";
    }
    if (d === "top") {
      window.scrollTo({ top: 0, behavior: "smooth" });
      return "Scrolled to top.";
    }
    if (d === "bottom") {
      window.scrollTo({ top: document.body ? document.body.scrollHeight : 0, behavior: "smooth" });
      return "Scrolled to bottom.";
    }
    window.scrollBy({ top: Math.round(window.innerHeight * 0.8), behavior: "smooth" });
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

  function sendReply(reply) {
    try {
      if (port) port.postMessage(reply);
    } catch (e) {}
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
      } else if (cmd === "clickAt") {
        reply.result = clickAtCoordinates(msg.xPct, msg.yPct);
      } else if (cmd === "type") {
        typeIntoElement(
          Number(msg.index || -1),
          msg.text || "",
          Boolean(msg.submit),
          function (resText) {
            sendReply({ reqId: reqId, ok: true, result: resText });
          }
        );
        return;
      } else if (cmd === "pressKey") {
        reply.result = pressKey(msg.key || "Enter");
      } else if (cmd === "findInPage") {
        reply.result = findInPage(msg.query || "");
      } else if (cmd === "visualMode") {
        reply.result = setVisualModes(Boolean(msg.readerMode), Boolean(msg.forceDark));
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
    sendReply(reply);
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
