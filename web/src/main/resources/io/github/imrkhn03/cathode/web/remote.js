(function () {
  'use strict';

  var PASS_KEY = 'cathode.pass';
  var NAME_KEY = 'cathode.name';
  var CLIENT_KEY = 'cathode.client';
  var CLOSE_NO_PASS = 4401;
  var CLOSE_IDLE = 4408;
  var CLOSE_LOCKED = 4429;

  function $(id) { return document.getElementById(id); }

  var store = {
    get: function (key) { try { return window.localStorage.getItem(key); } catch (e) { return null; } },
    set: function (key, value) { try { window.localStorage.setItem(key, value); } catch (e) { /* private mode */ } },
    drop: function (key) { try { window.localStorage.removeItem(key); } catch (e) { /* private mode */ } }
  };

  function takeToken() {
    var match = /^#t=([A-Za-z0-9_-]{22})$/.exec(window.location.hash);
    if (window.location.hash) window.history.replaceState(null, '', window.location.pathname);
    if (match) store.set(PASS_KEY, match[1]);
    return match ? match[1] : store.get(PASS_KEY);
  }

  function randomId() {
    var bytes = new Uint8Array(12);
    window.crypto.getRandomValues(bytes);
    return Array.prototype.map.call(bytes, function (b) { return ('0' + b.toString(16)).slice(-2); }).join('');
  }

  var token = takeToken();
  var name = store.get(NAME_KEY);
  var client = store.get(CLIENT_KEY);
  if (!client) { client = randomId(); store.set(CLIENT_KEY, client); }

  var socket = null;
  var me = null;
  var nextId = 1;
  var waiting = {};
  var retryMs = 500;
  var retryTimer = null;
  var asleep = false;
  var deck = [];
  var quizTimer = null;

  function el(tag, text, className) {
    var node = document.createElement(tag);
    if (text != null) node.textContent = text;
    if (className) node.className = className;
    return node;
  }

  function empty(node) { while (node.firstChild) node.removeChild(node.firstChild); }

  function show(screen) {
    ['join', 'expired', 'remote'].forEach(function (id) { $(id).hidden = id !== screen; });
  }

  function buzz(ms) { if (navigator.vibrate) navigator.vibrate(ms); }

  var toastTimer = null;
  function toast(text) {
    $('toast').textContent = text;
    $('toast').hidden = false;
    clearTimeout(toastTimer);
    toastTimer = setTimeout(function () { $('toast').hidden = true; }, 2600);
  }

  function online(yes, label) {
    $('dot').className = yes ? 'dot live' : 'dot';
    if (label) $('tv-name').textContent = label;
  }

  function expired(why) {
    store.drop(PASS_KEY);
    token = null;
    if (why) $('expired-why').textContent = why;
    show('expired');
  }

  function connect() {
    clearTimeout(retryTimer);
    if (!token || socket) return;
    asleep = false;
    var scheme = window.location.protocol === 'https:' ? 'wss://' : 'ws://';
    var ws = new WebSocket(scheme + window.location.host + '/ws');
    socket = ws;
    ws.onopen = function () { ws.send(JSON.stringify({ hello: token, name: name, client: client })); };
    ws.onmessage = function (message) {
      var data;
      try { data = JSON.parse(message.data); } catch (e) { return; }
      if (data.welcome) return ready(data.welcome);
      if (data.t === 'res' && waiting[data.id]) { waiting[data.id](data.reply); delete waiting[data.id]; }
      if (data.t === 'evt') onEvent(data.event);
    };
    ws.onclose = function (closed) {
      socket = null;
      me = null;
      Object.keys(waiting).forEach(function (id) { waiting[id]({ t: 'error', code: 'UNAVAILABLE', message: 'Not connected' }); });
      waiting = {};
      if (closed.code === CLOSE_NO_PASS) return expired();
      online(false, 'Reconnecting');
      if (closed.code === CLOSE_IDLE) { asleep = true; return online(false, 'Tap to reconnect'); }
      var wait = closed.code === CLOSE_LOCKED ? Math.max(1, parseInt(closed.reason, 10) || 30) * 1000 : retryMs;
      if (closed.code === CLOSE_LOCKED) online(false, 'Too many tries. Waiting');
      retryMs = Math.min(retryMs * 2, 10000);
      retryTimer = setTimeout(connect, wait + Math.random() * 300);
    };
  }

  function ready(welcome) {
    me = welcome;
    retryMs = 500;
    online(true, 'Connected');
    send({ t: 'status' }).then(function (reply) { if (reply.t === 'status') onStatus(reply.status); });
    send({ t: 'playing' }).then(function (reply) { if (reply.t === 'playing') onPlaying(reply.nowPlaying); });
    party('queue.list').then(function (reply) {
      var missing = reply.t === 'error' && reply.code === 'NOT_FOUND';
      $('tab-party').hidden = missing;
      if (missing) return;
      party('quiz.state');
      party('pick.state');
    });
  }

  function send(command) {
    return new Promise(function (resolve) {
      if (!socket || socket.readyState !== 1 || !me) {
        if (asleep) connect();
        return resolve({ t: 'error', code: 'UNAVAILABLE', message: 'Not connected' });
      }
      var id = nextId++;
      waiting[id] = resolve;
      socket.send(JSON.stringify({ t: 'req', id: id, command: command }));
    });
  }

  function act(command) {
    return send(command).then(function (reply) {
      if (reply.t === 'error') toast(reply.message);
      return reply;
    });
  }

  function party(action, args) {
    return send({ t: 'call', feature: 'party', action: action, args: args || {} }).then(function (reply) {
      if (reply.t === 'data') onParty(reply.data);
      return reply;
    });
  }

  function partyAct(action, args) {
    return party(action, args).then(function (reply) {
      if (reply.t === 'error') toast(reply.message);
      return reply;
    });
  }

  function onEvent(event) {
    if (event.t === 'status') onStatus(event.status);
    if (event.t === 'playing') onPlaying(event.nowPlaying);
    if (event.t === 'field') onField(event);
    if (event.t === 'feature' && event.feature === 'party') onParty(event.data);
  }

  function onStatus(status) {
    $('tv-name').textContent = status.name;
    $('volume').textContent = status.muted ? 'Muted' : 'Vol ' + status.volume + '/' + status.volumeMax;
  }

  function onPlaying(playing) {
    $('playing').hidden = !playing;
    if (!playing) return;
    var parts = [playing.title, playing.artist].filter(Boolean);
    $('playing').textContent = (playing.playing ? '\u25B6 ' : '\u2016 ') + (parts.length ? parts.join(' \u2014 ') : playing.app);
  }

  function onField(field) {
    $('typing').hidden = !field.focused;
    if (!field.focused) return;
    $('typing-hint').textContent = field.hint || 'The TV is waiting for text';
    $('typing-text').type = field.secret ? 'password' : 'text';
    $('typing-text').value = '';
  }

  function onParty(data) {
    if (!data || typeof data !== 'object') return;
    if (data.type === 'queue.state') renderQueue(data);
    if (data.type === 'quiz.state') renderQuiz(data);
    if (data.type === 'pick.deck') { deck = data.deck || []; renderDeck(); }
    if (data.type === 'pick.state') renderPick(data);
    if (data.type === 'quiz.buzz') { buzz([40, 40, 120]); toast('You buzzed first. Pick an answer'); }
    if (data.type === 'quiz.locked') { buzz(200); toast('Wrong. You sit this question out'); }
  }

  function renderQueue(queue) {
    var now = queue.current;
    $('queue-now').textContent = now ? 'Now: ' + now.title + ' (' + now.byName + ')' : 'Nothing is playing from the queue.';
    $('queue-skip').hidden = !now;
    $('queue-skip').textContent = 'Vote to skip (' + queue.skipVotes + ' of ' + queue.skipVotesNeeded + ')';
    var list = $('queue-list');
    empty(list);
    (queue.upcoming || []).forEach(function (item) {
      var row = el('li');
      row.appendChild(el('span', item.title + ' (' + item.byName + ')'));
      if (me && item.by === me.id) {
        var remove = el('button', 'Remove');
        remove.addEventListener('click', function () { partyAct('queue.withdraw', { id: item.id }); });
        row.appendChild(remove);
      }
      list.appendChild(row);
    });
  }

  function renderQuiz(quiz) {
    clearInterval(quizTimer);
    var mine = me ? me.id : '';
    var standings = quiz.standings || [];
    var playing = standings.some(function (entry) { return entry.id === mine; });
    var live = quiz.phase === 'open' || quiz.phase === 'answering';
    var myTurn = quiz.phase === 'answering' && quiz.answering && quiz.answering.id === mine;
    var lockedOut = (quiz.lockedOut || []).indexOf(mine) >= 0;

    $('quiz-join').hidden = playing || quiz.phase === 'none' || quiz.phase === 'finished';
    $('quiz-buzz').hidden = !(playing && quiz.phase === 'open');
    $('quiz-buzz').disabled = lockedOut;
    $('quiz-question').hidden = !quiz.question;
    $('quiz-question').textContent = quiz.question || '';

    var choices = $('quiz-choices');
    empty(choices);
    (quiz.choices || []).forEach(function (text, index) {
      var choice = el('button', text, quiz.phase === 'revealed' && quiz.answer === index ? 'right' : '');
      choice.disabled = !myTurn;
      choice.addEventListener('click', function () { buzz(15); partyAct('quiz.answer', { choice: index }); });
      choices.appendChild(choice);
    });

    function info(remainingMs) {
      var where = 'Round ' + quiz.round + ' of ' + quiz.rounds + ', question ' + quiz.number + ' of ' + quiz.of;
      if (quiz.phase === 'none') return 'No quiz is running.';
      if (quiz.phase === 'lobby') return playing ? 'You are in. Waiting for the host to start.' : 'A quiz is about to start.';
      if (quiz.phase === 'finished') return 'The quiz is over.';
      if (quiz.phase === 'revealed') return quiz.answeredBy ? quiz.answeredBy.name + ' got it.' : 'Nobody got it.';
      var clock = ' \u00B7 ' + Math.ceil(remainingMs / 1000) + ' s';
      if (myTurn) return 'Your turn. Pick an answer' + clock;
      if (quiz.phase === 'answering') return quiz.answering.name + ' is answering' + clock;
      return (lockedOut ? 'You sit this one out. ' : '') + where + clock;
    }

    var endsAt = Date.now() + (quiz.remainingMs || 0);
    $('quiz-info').textContent = info(quiz.remainingMs || 0);
    if (live) {
      quizTimer = setInterval(function () { $('quiz-info').textContent = info(Math.max(0, endsAt - Date.now())); }, 500);
    }

    var list = $('quiz-standings');
    empty(list);
    standings.forEach(function (entry) {
      var row = el('li', null, entry.id === mine ? 'me' : '');
      row.appendChild(el('span', entry.rank + '. ' + entry.name));
      row.appendChild(el('span', String(entry.score)));
      list.appendChild(row);
    });
  }

  var pick = { open: false };

  function renderPick(state) {
    pick = state;
    if (state.deck) deck = state.deck;
    renderDeck();
  }

  function renderDeck() {
    var mine = me ? me.id : '';
    var members = pick.members || [];
    var joined = members.some(function (member) { return member.id === mine; });
    var card = pick.open && joined ? deck[0] : null;
    var info = 'No group pick is running.';
    if (pick.open && !joined) info = 'Everyone votes on what to watch. ' + pick.titles + ' titles.';
    if (pick.open && joined) info = card ? 'Watch this?' : 'You are done. Waiting for the others.';
    if (!pick.open && pick.winner) info = 'Tonight: ' + pick.winner.title;
    if (!pick.open && pick.outcome === 'no_match') info = 'Nobody agreed on anything.';
    if (!pick.open && pick.outcome === 'cancelled') info = 'The pick was cancelled.';
    $('pick-info').textContent = info;
    $('pick-join').hidden = !pick.open || joined;
    $('pick-title').hidden = !card;
    $('pick-votes').hidden = !card;
    $('pick-title').textContent = card ? card.title : '';
    var list = $('pick-members');
    empty(list);
    if (!pick.open) return;
    members.forEach(function (member) {
      var row = el('li', null, member.id === mine ? 'me' : '');
      row.appendChild(el('span', member.name));
      row.appendChild(el('span', member.left ? member.left + ' left' : 'done'));
      list.appendChild(row);
    });
  }

  function vote(yes) {
    var card = deck[0];
    if (!card) return;
    buzz(15);
    deck = deck.slice(1);
    renderDeck();
    partyAct('pick.vote', { title: card.id, yes: yes });
  }

  function press(key) {
    buzz(10);
    act({ t: 'key', key: key });
  }

  function holdToRepeat(button) {
    var first = null;
    var again = null;
    function stop() {
      clearTimeout(first);
      clearInterval(again);
      button.classList.remove('down');
    }
    button.addEventListener('pointerdown', function (event) {
      event.preventDefault();
      stop();
      button.classList.add('down');
      press(button.dataset.key);
      if (!button.hasAttribute('data-repeat')) return;
      first = setTimeout(function () {
        again = setInterval(function () { press(button.dataset.key); }, 140);
      }, 420);
    });
    ['pointerup', 'pointercancel', 'pointerleave'].forEach(function (type) { button.addEventListener(type, stop); });
    button.addEventListener('contextmenu', function (event) { event.preventDefault(); });
    button.addEventListener('keydown', function (event) {
      if (event.key === 'Enter' || event.key === ' ') { event.preventDefault(); press(button.dataset.key); }
    });
  }

  var KEYBOARD = {
    ArrowUp: 'DPAD_UP', ArrowDown: 'DPAD_DOWN', ArrowLeft: 'DPAD_LEFT', ArrowRight: 'DPAD_RIGHT',
    Enter: 'OK', Escape: 'BACK', Backspace: 'BACK'
  };

  function wire() {
    Array.prototype.forEach.call(document.querySelectorAll('[data-key]'), holdToRepeat);
    Array.prototype.forEach.call(document.querySelectorAll('[data-seek]'), function (button) {
      button.addEventListener('click', function () {
        buzz(10);
        act({ t: 'seekBy', deltaMs: parseInt(button.dataset.seek, 10) });
      });
    });
    Array.prototype.forEach.call(document.querySelectorAll('[data-edit]'), function (button) {
      button.addEventListener('click', function () { act({ t: 'edit', action: button.dataset.edit }); });
    });
    Array.prototype.forEach.call(document.querySelectorAll('[data-view]'), function (tab) {
      tab.addEventListener('click', function () {
        Array.prototype.forEach.call(document.querySelectorAll('[data-view]'), function (other) {
          other.classList.toggle('on', other === tab);
          $('view-' + other.dataset.view).hidden = other !== tab;
        });
      });
    });
    $('typing').addEventListener('submit', function (event) {
      event.preventDefault();
      var text = $('typing-text').value;
      if (!text) return;
      act({ t: 'text', text: text }).then(function (reply) { if (reply.t === 'ok') $('typing-text').value = ''; });
    });
    $('queue-form').addEventListener('submit', function (event) {
      event.preventDefault();
      partyAct('queue.add', { link: $('queue-link').value.trim(), title: $('queue-title').value.trim() }).then(function (reply) {
        if (reply.t !== 'data') return;
        $('queue-link').value = '';
        $('queue-title').value = '';
        toast('Added to the queue');
      });
    });
    $('queue-skip').addEventListener('click', function () { partyAct('queue.voteSkip'); });
    $('quiz-join').addEventListener('click', function () { partyAct('quiz.join'); });
    $('quiz-buzz').addEventListener('pointerdown', function (event) {
      event.preventDefault();
      buzz(30);
      partyAct('quiz.buzz');
    });
    $('pick-join').addEventListener('click', function () { partyAct('pick.join'); });
    $('pick-yes').addEventListener('click', function () { vote(true); });
    $('pick-no').addEventListener('click', function () { vote(false); });
    $('join-form').addEventListener('submit', function (event) {
      event.preventDefault();
      name = $('join-name').value.trim() || 'Guest';
      store.set(NAME_KEY, name);
      show('remote');
      connect();
    });
    document.addEventListener('keydown', function (event) {
      var typing = /^(INPUT|TEXTAREA|BUTTON)$/.test(event.target.tagName);
      if (typing || $('remote').hidden || !KEYBOARD[event.key]) return;
      event.preventDefault();
      press(KEYBOARD[event.key]);
    });
    document.addEventListener('visibilitychange', function () {
      if (!document.hidden && !socket && name) connect();
    });
    document.addEventListener('pointerdown', function () { if (asleep) connect(); });
  }

  wire();
  if (!token) {
    expired('This page needs a guest pass.');
  } else if (!name) {
    show('join');
  } else {
    show('remote');
    connect();
  }
})();
