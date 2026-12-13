/* Android-specific glue between BebesQR and the local, bundled interface. */
(function (root) {
  'use strict';
  var active = null;
  var labels = {
    ru: ['Сканировать QR-код', 'Поместите QR-код в рамку.', 'Отмена'],
    en: ['Scan QR code', 'Place the QR code in the frame.', 'Cancel'],
    zh: ['扫描二维码', '将二维码放入框内。', '取消']
  };
  function copy() {
    try {
      var lang = JSON.parse(root.Bebes.state()).settings.lang;
      return labels[lang] || labels.ru;
    } catch (_) {
      return labels.ru;
    }
  }
  function announce(action, payload) {
    root.Bebes.act(action, JSON.stringify(payload));
  }
  function clear() {
    if (!active) return null;
    var old = active;
    active = null;
    if (old.stop) old.stop();
    if (old.overlay) old.overlay.remove();
    document.removeEventListener('visibilitychange', visibility);
    if (old.focus && old.focus.isConnected) old.focus.focus();
    return old;
  }
  function closeScanner() {
    var old = clear();
    if (old) announce('qr-close', {kind: old.kind});
    return !!old;
  }
  function visibility() {
    if (document.hidden) closeScanner();
  }
  function result(owner, value) {
    if (owner !== active) return;
    clear();
    announce('qr-result', {kind: owner.kind, url: value});
  }
  function failure(owner, code) {
    if (owner !== active) return;
    clear();
    announce('qr-error', {kind: owner.kind, error: code});
  }
  function element(tag, css, content) {
    var node = document.createElement(tag);
    node.style.cssText = css;
    if (content) node.textContent = content;
    return node;
  }
  function scan(kind) {
    clear();
    var words = copy(), overlay = element('section', 'position:fixed;inset:0;display:flex;flex-direction:column;justify-content:center;align-items:center;gap:14px;padding:24px;box-sizing:border-box;z-index:2147483646;background:#191523;color:#f0ecf8;font-family:system-ui,sans-serif;');
    overlay.setAttribute('role', 'dialog');
    overlay.setAttribute('aria-modal', 'true');
    overlay.setAttribute('aria-label', words[0]);
    var title = element('h2', 'font-size:22px;line-height:1.2;text-align:center;margin:0', words[0]);
    var frame = element('div', 'position:relative;width:min(100%,340px,52vh);aspect-ratio:1;border-radius:16px;overflow:hidden;background:#282134;');
    var video = element('video', 'width:100%;height:100%;object-fit:cover;');
    var guide = element('div', 'position:absolute;inset:12%;pointer-events:none;border:2px solid #c8adf1;border-radius:8px;box-shadow:0 0 0 100vmax rgba(25,21,35,.35);');
    var note = element('p', 'margin:0;color:#c4bbce;font-size:15px;text-align:center', words[1]);
    var cancel = element('button', 'padding:10px 28px;border:1px solid #8c779f;border-radius:12px;background:#32283f;color:#f0ecf8;font:inherit;min-height:44px;', words[2]);
    cancel.type = 'button';
    cancel.onclick = closeScanner;
    var owner = {kind: kind, overlay: overlay, focus: document.activeElement};
    active = owner;
    frame.append(video, guide);
    overlay.append(title, frame, note, cancel);
    document.body.appendChild(overlay);
    cancel.focus();
    document.addEventListener('visibilitychange', visibility);
    try {
      owner.stop = root.BebesQR.scan(video, function (value) {
        result(owner, value);
      }, function (err) {
        var denied = err && (err.name === 'NotAllowedError' || err.name === 'SecurityError');
        failure(owner, denied ? 'CAMERA_DENIED' : 'CAMERA_UNAVAILABLE');
      });
    } catch (_) { failure(owner, 'CAMERA_UNAVAILABLE'); }
  }
  async function image(base64, kind) {
    clear();
    var owner = {kind: kind};
    active = owner;
    try {
      if (typeof base64 !== 'string' || base64.length > 35 * 1024 * 1024) throw new Error('INVALID_IMAGE');
      var bytes = atob(base64);
      var data = new Uint8Array(bytes.length);
      for (var i=0; i<bytes.length; i++) data[i] = bytes.charCodeAt(i);
      var value = await root.BebesQR.fromFile(new Blob([data], {type:'image/jpeg'}));
      result(owner, value);
    } catch (err) {
      failure(owner, err && err.message === 'NO_QR' ? 'NO_QR' : 'INVALID_IMAGE');
    }
  }
  root.bebesScan = scan;
  root.closeBebesScanner = closeScanner;
  root.bebesImage = image;
})(window);
