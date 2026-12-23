(function () {
  'use strict';

  var csrf = '';

  function $(id) { return document.getElementById(id); }

  function el(tag, text, className) {
    var node = document.createElement(tag);
    if (text != null) node.textContent = text;
    if (className) node.className = className;
    return node;
  }

  function empty(node) { while (node.firstChild) node.removeChild(node.firstChild); }

  function note(text, bad, id) {
    var target = $(id || 'note');
    target.textContent = text || '';
    target.className = bad ? 'note bad' : 'note';
  }

  function api(method, path, body) {
    var options = { method: method, credentials: 'same-origin', cache: 'no-store', headers: {} };
    if (method !== 'GET') options.headers['X-Cathode-CSRF'] = csrf;
    if (body instanceof Blob) {
      options.body = body;
    } else if (body !== undefined) {
      options.headers['Content-Type'] = 'application/json';
      options.body = JSON.stringify(body);
    }
    return fetch('/admin/api' + path, options).then(function (response) {
      return response.text().then(function (text) {
        var data = null;
        try { data = text ? JSON.parse(text) : null; } catch (e) { data = null; }
        if (response.status === 401 && path !== '/signin') signedOut();
        return { ok: response.ok, status: response.status, data: data };
      });
    }, function () {
      return { ok: false, status: 0, data: { error: 'The TV did not answer' } };
    });
  }

  function why(result) {
    var data = result.data || {};
    return data.error || data.message || 'That did not work (' + result.status + ')';
  }

  function tell(done) {
    return function (result) {
      note(result.ok ? done : why(result), !result.ok);
      return result;
    };
  }

  function signedOut() {
    csrf = '';
    $('app').hidden = true;
    $('signin').hidden = false;
  }

  function signedIn(session) {
    csrf = session.csrf;
    $('signin').hidden = true;
    $('app').hidden = false;
    $('code').value = '';
    open('status');
  }

  function row(list, title, detail, action, run, danger) {
    var item = el('li');
    var text = el('span', title);
    if (detail) text.appendChild(el('small', detail));
    item.appendChild(text);
    if (action) {
      var button = el('button', action, danger ? 'danger' : '');
      button.addEventListener('click', run);
      item.appendChild(button);
    }
    list.appendChild(item);
  }

  function nothing(list, text) {
    if (!list.firstChild) list.appendChild(el('li', text, 'quiet'));
  }

  function facts(target, pairs) {
    empty(target);
    pairs.forEach(function (pair) {
      if (pair[1] == null || pair[1] === '') return;
      target.appendChild(el('dt', pair[0]));
      target.appendChild(el('dd', String(pair[1])));
    });
  }

  function when(ms) { return new Date(ms).toLocaleString(); }

  function loadStatus() {
    return api('GET', '/status').then(function (result) {
      if (!result.ok) return note(why(result), true);
      var status = result.data.status;
      var playing = result.data.nowPlaying;
      $('tv-name').textContent = status.name;
      facts($('status-facts'), [
        ['Mode', status.mode],
        ['Screen', status.screenOn ? 'On' : 'Off'],
        ['Volume', status.muted ? 'Muted' : status.volume + ' of ' + status.volumeMax],
        ['App', status.currentApp],
        ['Playing', playing ? [playing.title, playing.artist].filter(Boolean).join(' \u2014 ') || playing.app : null],
        ['Battery', status.batteryPercent == null ? null : status.batteryPercent + '%'],
        ['Temperature', status.batteryCelsius == null ? null : status.batteryCelsius + ' \u00B0C'],
        ['Wi-Fi', status.wifiRssi == null ? null : status.wifiRssi + ' dBm'],
        ['Guests connected', result.data.guests.length]
      ]);
      var guests = $('guests');
      empty(guests);
      result.data.guests.forEach(function (guest) { row(guests, guest.name, guest.deviceId); });
      nothing(guests, 'Nobody.');
      var select = $('call-feature');
      if (select.options.length !== result.data.features.length) {
        empty(select);
        result.data.features.forEach(function (name) { select.appendChild(el('option', name)); });
      }
    });
  }

  function loadPeople() {
    api('GET', '/remotes').then(function (result) {
      var list = $('remotes');
      empty(list);
      (result.data || []).forEach(function (remote) {
        var detail = remote.role.toLowerCase() + (remote.connected ? ', connected' : '') + ', paired ' + when(remote.pairedAtMs);
        row(list, remote.name, detail, 'Revoke', function () {
          if (!window.confirm('Unpair ' + remote.name + '?')) return;
          api('DELETE', '/remotes/' + encodeURIComponent(remote.id)).then(tell('Remote revoked')).then(loadPeople);
        }, true);
      });
      nothing(list, 'No remotes are paired.');
    });
    api('GET', '/passes').then(function (result) {
      var list = $('passes');
      empty(list);
      (result.data || []).forEach(function (pass) {
        row(list, pass.label, 'until ' + when(pass.expiresAtMs), 'Revoke', function () {
          api('DELETE', '/passes/' + encodeURIComponent(pass.id)).then(tell('Pass revoked')).then(loadPeople);
        }, true);
      });
      nothing(list, 'No guest passes.');
    });
    loadStatus();
  }

  function loadApps() {
    api('GET', '/apps').then(function (result) {
      var list = $('apps');
      empty(list);
      ((result.data || {}).apps || []).forEach(function (app) {
        row(list, app.label, app.packageName, 'Open', function () {
          api('POST', '/launch', { packageName: app.packageName }).then(tell(app.label + ' opened'));
        });
      });
      nothing(list, 'No apps.');
    });
  }

  function loadUpdate() {
    note('Checking\u2026');
    api('GET', '/update').then(function (result) {
      if (!result.ok) return note(why(result), true);
      var offer = result.data.offer;
      note(offer ? 'Version ' + offer.version + ' is available' : 'This TV is up to date');
      facts($('update-facts'), [
        ['Installed', result.data.currentVersion],
        ['Available', offer ? offer.version + (offer.prerelease ? ' (pre-release)' : '') : null],
        ['Size', offer ? (offer.sizeBytes / 1048576).toFixed(1) + ' MB' : null],
        ['Checksum', offer ? (offer.sha256 || 'not published') : null]
      ]);
      $('update-notes').hidden = !(offer && offer.notes);
      $('update-notes').textContent = offer ? offer.notes : '';
      $('update-install').hidden = !offer;
    });
  }

  var LOADERS = { status: loadStatus, people: loadPeople, apps: loadApps, features: loadStatus };

  function open(tab) {
    note('');
    Array.prototype.forEach.call(document.querySelectorAll('[data-tab]'), function (button) {
      button.classList.toggle('on', button.dataset.tab === tab);
      $('tab-' + button.dataset.tab).hidden = button.dataset.tab !== tab;
    });
    if (LOADERS[tab]) LOADERS[tab]();
  }

  function upload(inputId, path, done) {
    var file = $(inputId).files[0];
    if (!file) return note('Choose a file first', true);
    api('POST', path, file).then(tell(done));
  }

  Array.prototype.forEach.call(document.querySelectorAll('[data-tab]'), function (button) {
    button.addEventListener('click', function () { open(button.dataset.tab); });
  });
  Array.prototype.forEach.call(document.querySelectorAll('[data-key]'), function (button) {
    button.addEventListener('click', function () {
      api('POST', '/key', { key: button.dataset.key }).then(function (result) {
        if (!result.ok) note(why(result), true);
        loadStatus();
      });
    });
  });
  Array.prototype.forEach.call(document.querySelectorAll('[data-power]'), function (button) {
    button.addEventListener('click', function () {
      var action = button.dataset.power;
      if (action === 'reboot' && !window.confirm('Reboot the TV now?')) return;
      api('POST', '/power', { action: action }).then(tell('Done')).then(loadStatus);
    });
  });

  $('show-code').addEventListener('click', function () {
    api('POST', '/code').then(function (result) {
      note(result.ok ? 'Look at the TV for the code' : why(result), !result.ok, 'signin-note');
      if (result.ok) $('code').focus();
    });
  });
  $('signin-form').addEventListener('submit', function (event) {
    event.preventDefault();
    api('POST', '/signin', { code: $('code').value.trim() }).then(function (result) {
      if (result.ok) return signedIn(result.data);
      note(why(result), true, 'signin-note');
      $('code').value = '';
    });
  });
  $('signout').addEventListener('click', function () { api('POST', '/signout').then(signedOut); });

  $('pass-form').addEventListener('submit', function (event) {
    event.preventDefault();
    var hours = parseInt($('pass-hours').value, 10) || 12;
    api('POST', '/passes', { label: $('pass-label').value, hours: hours }).then(function (result) {
      note(result.ok ? 'Pass created' : why(result), !result.ok);
      $('pass-made').hidden = !result.ok;
      $('pass-url').value = result.ok ? result.data.url : '';
      $('pass-label').value = '';
      loadPeople();
    });
  });
  $('pass-copy').addEventListener('click', function () {
    $('pass-url').select();
    var copied = navigator.clipboard ? navigator.clipboard.writeText($('pass-url').value) : Promise.reject();
    copied.then(function () { note('Link copied'); }, function () { note('Select the link and copy it by hand', true); });
  });
  $('revoke-passes').addEventListener('click', function () {
    if (!window.confirm('Disconnect every guest?')) return;
    api('DELETE', '/passes').then(tell('Every pass revoked')).then(loadPeople);
  });

  $('call-form').addEventListener('submit', function (event) {
    event.preventDefault();
    var args;
    try { args = JSON.parse($('call-args').value || '{}'); } catch (e) { return note('The arguments are not valid JSON', true); }
    var body = { feature: $('call-feature').value, action: $('call-action').value.trim(), args: args };
    api('POST', '/call', body).then(function (result) {
      note(result.ok ? 'Called' : why(result), !result.ok);
      $('call-reply').textContent = JSON.stringify(result.data, null, 2);
    });
  });

  $('backup-put').addEventListener('click', function () {
    if (window.confirm('Replace this TV\u2019s settings with the backup?')) upload('backup-file', '/backup', 'Backup restored');
  });
  $('adapter-put').addEventListener('click', function () { upload('adapter-file', '/adapter', 'Adapter override installed'); });
  $('tv-build-put').addEventListener('click', function () {
    var file = $('tv-build-file').files[0];
    if (!file) return note('Choose a file first', true);
    note('Uploading and checking the file\u2026');
    api('POST', '/tv-build' + ($('tv-build-replace').checked ? '?replace=1' : ''), file).then(function (result) {
      note(result.ok ? result.data.message : why(result), !result.ok);
    });
  });
  $('update-check').addEventListener('click', loadUpdate);
  $('update-install').addEventListener('click', function () {
    if (!window.confirm('Install the update now? The TV will restart the app.')) return;
    api('POST', '/update/install').then(tell('The update is installing'));
  });

  api('GET', '/session').then(function (result) {
    if (result.ok) signedIn(result.data); else signedOut();
  });
})();
