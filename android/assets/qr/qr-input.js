/* Bebes Client offline QR input. Load jsqr.min.js before this script. */
(function (root) {
  'use strict';

  function decodeFrame(source, width, height, maxEdge) {
    if (!(width > 0 && height > 0)) return null;
    var scale = Math.min(1, maxEdge / Math.max(width, height));
    var canvas = document.createElement('canvas');
    canvas.width = Math.max(1, Math.round(width * scale));
    canvas.height = Math.max(1, Math.round(height * scale));
    try {
      var context = canvas.getContext('2d', {willReadFrequently: true});
      if (!context) throw new Error('IMAGE_UNAVAILABLE');
      context.fillStyle = '#fff';
      context.fillRect(0, 0, canvas.width, canvas.height);
      context.drawImage(source, 0, 0, canvas.width, canvas.height);
      var image = context.getImageData(0, 0, canvas.width, canvas.height);
      var result = root.jsQR(image.data, image.width, image.height, {inversionAttempts: 'attemptBoth'});
      return result && result.data ? result.data : null;
    } finally {
      canvas.width = canvas.height = 1;
    }
  }

  async function fromFile(file) {
    if (!(file instanceof Blob) || !file.size || file.size > 25 * 1024 * 1024) {
      throw new Error('INVALID_IMAGE');
    }
    var url = URL.createObjectURL(file);
    var image = new Image();
    try {
      await new Promise(function (resolve, reject) {
        image.onload = resolve;
        image.onerror = function () { reject(new Error('INVALID_IMAGE')); };
        image.src = url;
      });
      if (image.naturalWidth * image.naturalHeight > 100000000) throw new Error('INVALID_IMAGE');
      var value = decodeFrame(image, image.naturalWidth, image.naturalHeight, 1200);
      if (!value && Math.max(image.naturalWidth, image.naturalHeight) > 1200) {
        value = decodeFrame(image, image.naturalWidth, image.naturalHeight, 2200);
      }
      if (!value) throw new Error('NO_QR');
      return value;
    } finally {
      image.onload = image.onerror = null;
      URL.revokeObjectURL(url);
    }
  }

  // A synchronous cancel handle also covers navigation while permission is pending.
  function scan(video, onResult, onError) {
    var stopped = false, stream = null, timer = null;
    function stop() {
      stopped = true;
      clearTimeout(timer);
      if (stream) stream.getTracks().forEach(function (track) { track.stop(); });
      if (video.srcObject === stream) video.srcObject = null;
      root.removeEventListener('pagehide', stop);
      document.removeEventListener('visibilitychange', onVisibility);
    }
    function onVisibility() {
      if (document.hidden) stop();
    }
    function fail(err) {
      if (!stopped) {
        stop();
        if (onError) onError(err);
      }
    }
    function sample() {
      if (stopped) return;
      try {
        if (video.readyState >= 2) {
          var value = decodeFrame(video, video.videoWidth, video.videoHeight, 960);
          if (value) { stop(); onResult(value); return; }
        }
        timer = setTimeout(sample, 230);
      } catch (err) { fail(err); }
    }
    root.addEventListener('pagehide', stop);
    document.addEventListener('visibilitychange', onVisibility);
    (async function () {
      if (!navigator.mediaDevices || !navigator.mediaDevices.getUserMedia) throw new Error('CAMERA_UNAVAILABLE');
      var granted = await navigator.mediaDevices.getUserMedia({
        audio: false, video: {facingMode: {ideal: 'environment'}, width: {ideal: 1280}, height: {ideal: 720}}
      });
      if (stopped) { granted.getTracks().forEach(function (track) { track.stop(); }); return; }
      stream = granted;
      video.muted = true;
      video.setAttribute('playsinline', '');
      video.srcObject = stream;
      await video.play();
      sample();
    })().catch(fail);
    return stop;
  }

  root.BebesQR = {fromFile: fromFile, scan: scan};
})(window);
