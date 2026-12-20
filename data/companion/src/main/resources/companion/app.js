/* MagStrem companion page (GPL-3.0). All text from the TV is inserted with textContent, never as HTML. */
(function () {
  'use strict';
  var C = window.MagCrypto;
  var session = null; // { sid, keys, n }  (memory only: reloading the page means pairing again)
  var main = document.getElementById('main');
  var statusEl = document.getElementById('status');

  function el(tag, attrs, children) {
    var e = document.createElement(tag);
    Object.keys(attrs || {}).forEach(function (k) {
      if (k === 'text') e.textContent = attrs[k];
      else if (k === 'onclick') e.addEventListener('click', attrs[k]);
      else e.setAttribute(k, attrs[k]);
    });
    (children || []).forEach(function (c) { if (c) e.appendChild(c); });
    return e;
  }
  function status(msg, error) { statusEl.textContent = msg || ''; statusEl.className = error ? 'error' : ''; }
  function field(label, id, type, placeholder) {
    return el('div', {}, [el('label', { for: id, text: label }), el('input', { id: id, type: type || 'text', placeholder: placeholder || '', autocomplete: 'off' })]);
  }
  function val(id) { return document.getElementById(id).value.trim(); }

  async function post(path, body) {
    var r = await fetch(path, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body), cache: 'no-store' });
    var data = await r.json().catch(function () { return {}; });
    if (!r.ok) throw new Error(data.error || ('HTTP ' + r.status));
    return data;
  }

  async function pair(code, qr) {
    status('Pairing…');
    var mine = C.keyPair();
    var start = await post('/api/pair/start', { a: mine.pub.toString(16) });
    var keys = C.deriveKeys(mine, start.b, code, qr);
    var proof = C.hex(C.hmac(keys.mac, C.utf8('client|' + start.hid)));
    var done = await post('/api/pair/finish', { hid: start.hid, proof: proof, qr: qr ? 'true' : 'false' });
    // The TV proves it derived the same keys (stops a fake TV on the network).
    if (C.hex(C.hmac(keys.mac, C.utf8('server|' + start.hid))) !== done.proof) throw new Error('The TV could not be verified');
    session = { sid: done.sid, keys: keys, n: 0 };
    history.replaceState(null, '', '/'); // drop the one-time QR secret from the address bar
    status('Connected to your TV');
    showDashboard('watch');
  }

  async function rpc(method, params) {
    session.n += 1;
    var reply = await post('/api/rpc', C.seal(session.keys, session.sid, session.n, JSON.stringify({ method: method, params: params || {} })));
    var data = JSON.parse(C.open(session.keys, session.sid, reply));
    if (!data.ok) throw new Error(data.error);
    return data.result;
  }

  async function act(fn, okMsg) {
    try { status('Working…'); var m = await fn(); status(typeof m === 'string' ? m : (okMsg || 'Done')); }
    catch (e) {
      status(e.message, true);
      if (/Session expired|pair again/.test(e.message)) { session = null; showPairing(); }
    }
  }

  function showPairing(prefill) {
    main.textContent = '';
    main.appendChild(el('div', { class: 'panel' }, [
      el('p', { text: 'Enter the 6-digit code shown on your TV (Settings → Phone & web setup).' }),
      el('input', { id: 'code', class: 'code', inputmode: 'numeric', maxlength: '6', autocomplete: 'one-time-code', value: prefill || '' }),
      el('button', { text: 'Connect', onclick: function () { act(function () { return pair(val('code'), null); }, 'Connected'); } }),
    ]));
  }

  var tabs = [['watch', 'Watch'], ['playlists', 'Playlists'], ['guide', 'TV guide'], ['channels', 'Channels'], ['favourites', 'Favourites'], ['profiles', 'Profiles'], ['keys', 'API keys'], ['settings', 'Settings']];

  async function showDashboard(tab) {
    main.textContent = '';
    main.appendChild(el('div', { class: 'tabs' }, tabs.map(function (t) {
      return el('button', { text: t[1], class: t[0] === tab ? 'on' : '', onclick: function () { showDashboard(t[0]); } });
    })));
    var body = el('div', {});
    main.appendChild(body);
    try { await views[tab](body, tab === 'watch' ? null : await rpc('status')); } catch (e) { status(e.message, true); }
  }

  // While this page is on screen, a light call every few minutes keeps the TV from ending the session as unused.
  // A hidden tab sends nothing, so a phone put away is disconnected after 30 minutes as usual.
  setInterval(function () {
    if (session && document.visibilityState === 'visible') rpc('watch.ping').catch(function () {});
  }, 4 * 60 * 1000);

  /** One row from the TV: what it is, and Play / Open buttons that act on the TV (a random handle, nothing else). */
  function watchRow(item) {
    var buttons = [];
    if (item.play) buttons.push(el('button', { text: 'Play', onclick: function () { act(function () { return rpc('watch.pick', { h: item.h, action: 'play' }); }); } }));
    if (item.open) buttons.push(el('button', { class: 'secondary', text: 'Open', onclick: function () { act(function () { return rpc('watch.pick', { h: item.h, action: 'open' }); }); } }));
    return el('div', { class: 'row' }, [
      el('div', {}, [el('div', { text: item.title }), item.sub ? el('div', { class: 'muted', text: item.sub }) : null]),
      el('div', { class: 'actions' }, buttons),
    ]);
  }
  function watchSection(parent, heading, items, empty) {
    if (!items.length && !empty) return;
    parent.appendChild(el('h2', { text: heading }));
    parent.appendChild(el('div', { class: 'panel' }, items.length ? items.map(watchRow) : [el('p', { class: 'muted', text: empty })]));
  }

  var views = {
    watch: async function (body) {
      var results = el('div', {});
      var lists = el('div', {});
      async function search() {
        var q = val('watchQ');
        var r = await rpc('watch.search', { query: q });
        results.textContent = '';
        watchSection(results, 'On now', r.onNow);
        watchSection(results, 'Channels', r.channels);
        watchSection(results, 'Films and series', r.titles);
        if (!r.onNow.length && !r.channels.length && !r.titles.length) results.appendChild(el('p', { class: 'muted', text: 'Nothing found for ' + q }));
        return ' ';
      }
      async function loadLists() {
        var l = await rpc('watch.lists');
        lists.textContent = '';
        watchSection(lists, 'Continue watching', l['continue']);
        watchSection(lists, 'My list', l.myList);
        watchSection(lists, 'Favourite channels', l.favorites);
        watchSection(lists, 'Recent channels', l.recent);
        if (!l['continue'].length && !l.myList.length && !l.favorites.length && !l.recent.length) lists.appendChild(el('p', { class: 'muted', text: 'Search above to find something to watch.' }));
        return ' ';
      }
      var form = el('form', { class: 'panel' }, [
        field('Search channels, programmes, films and series', 'watchQ', 'search', 'e.g. news'),
        el('button', { type: 'submit', text: 'Search' }),
        el('button', { type: 'button', class: 'secondary', text: 'Refresh lists', onclick: function () { act(loadLists, ' '); } }),
      ]);
      form.addEventListener('submit', function (e) { e.preventDefault(); act(search, ' '); });
      body.appendChild(form);
      body.appendChild(results);
      body.appendChild(lists);
      await loadLists();
    },
    playlists: function (body, s) {
      body.appendChild(el('h2', { text: 'Your playlists' }));
      body.appendChild(el('div', { class: 'panel' }, s.playlists.length ? s.playlists.map(function (p) {
        return el('div', { class: 'row' }, [
          el('div', {}, [el('div', { text: p.name }), el('div', { class: 'muted', text: p.type + (p.lastError ? ' · ' + p.lastError : '') })]),
          el('div', {}, [
            el('button', { class: 'secondary', text: 'Refresh', onclick: function () { act(function () { return rpc('playlist.refresh', { id: p.id }); }, 'Refreshing on the TV'); } }),
            el('button', { class: 'danger', text: 'Remove', onclick: function () { if (confirm('Remove ' + p.name + '?')) act(async function () { await rpc('playlist.delete', { id: p.id }); showDashboard('playlists'); }, 'Removed'); } }),
          ]),
        ]);
      }) : [el('p', { class: 'muted', text: 'No playlists yet.' })]));
      body.appendChild(el('h2', { text: 'Add an M3U playlist' }));
      body.appendChild(el('div', { class: 'panel' }, [
        field('Name', 'm3uName'), field('Playlist URL', 'm3uUrl', 'url', 'https://…'), field('Guide (XMLTV) URL, optional', 'm3uEpg', 'url'),
        el('button', { text: 'Add playlist', onclick: function () { act(async function () { await rpc('playlist.addM3u', { name: val('m3uName'), url: val('m3uUrl'), epgUrl: val('m3uEpg') }); showDashboard('playlists'); }, 'Added; the TV is loading it'); } }),
      ]));
      body.appendChild(el('h2', { text: 'Add an Xtream Codes account' }));
      body.appendChild(el('div', { class: 'panel' }, [
        field('Name', 'xName'), field('Server address', 'xServer', 'url', 'http://provider.example:8080'), field('User name', 'xUser'), field('Password', 'xPass', 'password'),
        el('button', { text: 'Add account', onclick: function () { act(async function () { await rpc('playlist.addXtream', { name: val('xName'), server: val('xServer'), username: val('xUser'), password: val('xPass') }); showDashboard('playlists'); }, 'Added; the TV is loading it'); } }),
      ]));
    },
    guide: function (body, s) {
      body.appendChild(el('h2', { text: 'Guide sources' }));
      body.appendChild(el('div', { class: 'panel' }, s.epgSources.length ? s.epgSources.map(function (g) {
        return el('div', { class: 'row' }, [el('div', { text: g.name }), el('button', { class: 'danger', text: 'Remove', onclick: function () { act(async function () { await rpc('epg.delete', { id: g.id }); showDashboard('guide'); }); } })]);
      }) : [el('p', { class: 'muted', text: 'No separate guide sources.' })]));
      body.appendChild(el('div', { class: 'panel' }, [
        field('Name', 'epgName'), field('XMLTV URL', 'epgUrl', 'url'),
        el('button', { text: 'Add guide', onclick: function () { act(async function () { await rpc('epg.add', { name: val('epgName'), url: val('epgUrl') }); showDashboard('guide'); }, 'Added; the TV is loading it'); } }),
      ]));
    },
    channels: function (body, s) {
      body.appendChild(el('h2', { text: 'Channels and groups (current profile)' }));
      if (!s.playlists.length) { body.appendChild(el('p', { class: 'muted', text: 'Add a playlist first.' })); return; }
      var pick = el('select', { id: 'chPlaylist' }, s.playlists.map(function (p) { return el('option', { value: String(p.id), text: p.name }); }));
      var groups = el('div', { class: 'panel' });
      var list = el('div', { class: 'panel' });
      body.appendChild(el('div', { class: 'panel' }, [el('label', { for: 'chPlaylist', text: 'Playlist' }), pick]));
      body.appendChild(groups);
      body.appendChild(list);
      function pid() { return Number(pick.value); }

      async function loadGroups() {
        var gs = await rpc('groups.list', { id: pid() });
        groups.textContent = '';
        list.textContent = '';
        groups.appendChild(el('h3', { text: 'Groups' }));
        if (!gs.length) groups.appendChild(el('p', { class: 'muted', text: 'This playlist has no groups.' }));
        gs.forEach(function (g) {
          var allHidden = g.total > 0 && g.hidden === g.total;
          groups.appendChild(el('div', { class: 'row' }, [
            el('div', { text: g.name + '  (' + g.total + (g.hidden ? ', ' + g.hidden + ' hidden' : '') + ')' }),
            el('button', { class: 'secondary', text: 'Channels', onclick: function () { act(function () { return loadChannels(g); }, ' '); } }),
            el('button', { class: allHidden ? '' : 'danger', text: allHidden ? 'Show group' : 'Hide group', onclick: function () {
              act(async function () { var n = await rpc('groups.hide', { id: pid(), groupId: g.id, hidden: !allHidden }); await loadGroups(); return n + ' channels ' + (allHidden ? 'shown' : 'hidden'); });
            } }),
          ]));
        });
      }

      async function loadChannels(g) {
        var cs = await rpc('channels.list', { id: pid(), groupId: g.id });
        list.textContent = '';
        list.appendChild(el('h3', { text: g.name }));
        var boxes = [];
        function selected() { return boxes.filter(function (b) { return b.box.checked; }).map(function (b) { return b.id; }); }
        function bulk(hidden) {
          return function () {
            act(async function () {
              var ids = selected();
              if (!ids.length) return 'Tick some channels first';
              var n = await rpc('channels.hide', { ids: ids, hidden: hidden });
              await loadChannels(g);
              return n + ' channels ' + (hidden ? 'hidden' : 'shown');
            });
          };
        }
        var all = el('input', { type: 'checkbox', id: 'chAll' });
        all.addEventListener('change', function () { boxes.forEach(function (b) { b.box.checked = all.checked; }); });
        list.appendChild(el('div', { class: 'row' }, [
          el('label', { for: 'chAll', text: 'Select all' }), all,
          el('button', { class: 'danger', text: 'Hide selected', onclick: bulk(true) }),
          el('button', { class: 'secondary', text: 'Show selected', onclick: bulk(false) }),
        ]));
        cs.forEach(function (c) {
          var box = el('input', { type: 'checkbox', id: 'ch_' + c.id });
          boxes.push({ id: c.id, box: box });
          var guideRow = el('div', {});
          list.appendChild(el('div', { class: 'row' }, [
            box,
            el('label', { for: 'ch_' + c.id, text: c.number + '  ' + c.name + (c.hidden ? '  (hidden)' : '') + (c.offline ? '  (offline)' : '') }),
            el('span', { class: 'muted', text: c.guide ? 'Guide: ' + c.guide : 'No guide' }),
            el('button', { class: 'secondary', text: 'Change guide', onclick: function () { guideRow.textContent = ''; guideRow.appendChild(guidePicker(c, g)); } }),
          ]));
          list.appendChild(guideRow);
        });
      }

      function guidePicker(c, g) {
        var qid = 'gq_' + c.id;
        var results = el('div', {});
        async function search() {
          var opts = await rpc('epg.channels', { query: val(qid) });
          results.textContent = '';
          if (!opts.length) results.appendChild(el('p', { class: 'muted', text: 'No guide channels match.' }));
          opts.forEach(function (o) {
            results.appendChild(el('div', { class: 'row' }, [
              el('div', { text: o.name + '  (' + o.xmltvId + ')' }),
              el('button', { text: 'Use', onclick: function () { act(async function () { await rpc('epg.assign', { id: c.id, sourceId: o.sourceId, xmltvId: o.xmltvId }); await loadChannels(g); }, 'Guide linked'); } }),
            ]));
          });
        }
        return el('div', { class: 'panel' }, [field('Guide channel for ' + c.name, qid, 'search', 'e.g. bbc one'), el('button', { text: 'Search', onclick: function () { act(search, ' '); } }), results]);
      }

      pick.addEventListener('change', function () { act(loadGroups, ' '); });
      act(loadGroups, ' ');
    },
    favourites: function (body) {
      body.appendChild(el('h2', { text: 'Favourite channels (current profile)' }));
      var order = el('div', { class: 'panel' });
      body.appendChild(order);
      async function loadOrder() {
        var favs = await rpc('favorites.list');
        order.textContent = '';
        order.appendChild(el('h3', { text: 'Order' }));
        if (!favs.length) order.appendChild(el('p', { class: 'muted', text: 'No favourites yet.' }));
        function move(i, d) {
          return function () {
            var ids = favs.map(function (f) { return f.id; });
            var j = i + d;
            if (j < 0 || j >= ids.length) return;
            ids.splice(j, 0, ids.splice(i, 1)[0]);
            act(async function () { await rpc('favorites.reorder', { ids: ids }); await loadOrder(); }, 'Order saved on the TV');
          };
        }
        favs.forEach(function (f, i) {
          order.appendChild(el('div', { class: 'row' }, [
            el('div', { text: (i + 1) + '.  ' + f.name }),
            el('button', { class: 'secondary', text: '↑', 'aria-label': 'Move ' + f.name + ' up', onclick: move(i, -1) }),
            el('button', { class: 'secondary', text: '↓', 'aria-label': 'Move ' + f.name + ' down', onclick: move(i, 1) }),
          ]));
        });
      }
      act(loadOrder, ' ');
      var results = el('div', { class: 'panel' });
      async function search() {
        var list = await rpc('channels.search', { query: val('chq') });
        results.textContent = '';
        if (!list.length) results.appendChild(el('p', { class: 'muted', text: 'No channels match.' }));
        list.forEach(function (c) {
          results.appendChild(el('div', { class: 'row' }, [
            el('div', { text: c.number + '  ' + c.name }),
            el('button', { class: c.favorite ? 'secondary' : '', text: c.favorite ? '★ Favourite' : '☆ Add', onclick: function () { act(async function () { await rpc('channels.favorite', { id: c.id }); await search(); await loadOrder(); }); } }),
          ]));
        });
      }
      body.appendChild(el('div', { class: 'panel' }, [field('Search channels', 'chq', 'search', 'e.g. news'), el('button', { text: 'Search', onclick: function () { act(search, ' '); } })]));
      body.appendChild(results);
    },
    profiles: function (body, s) {
      body.appendChild(el('h2', { text: 'Profiles' }));
      body.appendChild(el('div', { class: 'panel' }, s.profiles.map(function (p) {
        var id = 'pn' + p.id;
        return el('div', { class: 'row' }, [
          el('input', { id: id, value: p.name }),
          el('div', {}, [
            el('button', { class: 'secondary', text: 'Rename', onclick: function () { act(async function () { await rpc('profile.rename', { id: p.id, name: val(id) }); showDashboard('profiles'); }); } }),
            p.active ? el('span', { class: 'muted', text: 'Active' }) : el('button', { text: 'Use', onclick: function () { act(async function () { await rpc('profile.switch', { id: p.id }); showDashboard('profiles'); }); } }),
          ]),
        ]);
      })));
      body.appendChild(el('div', { class: 'panel' }, [field('New profile name', 'newProfile'), el('button', { text: 'Add profile', onclick: function () { act(async function () { await rpc('profile.add', { name: val('newProfile') }); showDashboard('profiles'); }); } })]));
    },
    keys: async function (body) {
      // Keys are checked by the TV with each service before they are saved. Nothing stored is ever sent back:
      // the TV only answers with masks such as ••••a8f9.
      var k = await rpc('keys.status');
      function save(method, params, tab) {
        return function () { act(async function () { var r = await rpc(method, params()); await showDashboard(tab); return r.message; }); };
      }
      body.appendChild(el('h2', { text: 'TMDB (posters, details, cast)' }));
      body.appendChild(el('div', { class: 'panel' }, [
        el('p', { class: 'muted', text: 'Status: ' + k.tmdb + (k.tmdbKey ? ' · API key ' + k.tmdbKey : '') + (k.tmdbToken ? ' · token ' + k.tmdbToken : '') }),
        el('p', { class: 'muted', text: 'Free key: themoviedb.org → Settings → API. Paste either the API key or the read access token.' }),
        field('API key (v3)', 'tmdbKey', 'password'), field('Read access token (v4)', 'tmdbToken', 'password'),
        el('button', { text: 'Check and save', onclick: save('keys.setTmdb', function () { return { apiKey: val('tmdbKey'), readToken: val('tmdbToken') }; }, 'keys') }),
      ]));
      body.appendChild(el('h2', { text: 'OMDb (IMDb and Rotten Tomatoes ratings)' }));
      body.appendChild(el('div', { class: 'panel' }, [
        el('p', { class: 'muted', text: k.omdb ? 'Saved: ' + k.omdb : 'Not configured. Free key: omdbapi.com/apikey.aspx' }),
        field('OMDb key', 'omdbKey', 'password'),
        el('button', { text: 'Save', onclick: save('keys.setOmdb', function () { return { key: val('omdbKey') }; }, 'keys') }),
      ]));
      body.appendChild(el('h2', { text: 'WeTrakr (scrobbling)' }));
      body.appendChild(el('div', { class: 'panel' }, [
        el('p', { class: 'muted', text: 'Status: ' + k.wetrakr + (k.wetrakrKey ? ' · app key ' + k.wetrakrKey : '') + (k.wetrakrSignedIn ? ' · account signed in' : '') }),
        el('p', { class: 'muted', text: 'Register your own WeTrakr app (see api.wetrakr.com) and paste its app key. Then sign in to your account on the TV.' }),
        field('WeTrakr app key', 'wtKey', 'password'),
        el('button', { text: 'Check and save', onclick: save('keys.setWeTrakr', function () { return { appKey: val('wtKey') }; }, 'keys') }),
      ]));
    },
    settings: function (body, s) {
      body.appendChild(el('h2', { text: 'Settings' }));
      var panel = el('div', { class: 'panel' });
      s.settings.forEach(function (opt) {
        var sel = el('select', { id: 'set_' + opt.key }, opt.options.map(function (o) {
          var e = el('option', { value: o.value, text: o.label }); if (o.value === opt.value) e.selected = true; return e;
        }));
        sel.addEventListener('change', function () { act(function () { return rpc('settings.set', { key: opt.key, value: sel.value }); }, 'Saved on the TV'); });
        panel.appendChild(el('div', {}, [el('label', { for: 'set_' + opt.key, text: opt.label }), sel]));
      });
      body.appendChild(panel);
    },
  };

  // QR link: #c=<code>&k=<one-time secret>. Both expire within minutes and pair a single device.
  var frag = new URLSearchParams(location.hash.slice(1));
  if (frag.get('c') && frag.get('k')) {
    showPairing(frag.get('c'));
    act(function () { return pair(frag.get('c'), frag.get('k')); }, 'Connected');
  } else showPairing('');
})();
