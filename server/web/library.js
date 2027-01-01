'use strict';
const $ = id => document.getElementById(id);
const host = location.host;
const requestHint = 'Choose a name you’ll recognize in the server dashboard.';
const limit = 48;
let titles = [], category = 'all', shown = limit, player = null, poll = null;
let loading = false, connecting = false, pendingName = '';
$('host').textContent = $('server').textContent = host;

function element(tag, className, text) {
    const node = document.createElement(tag);
    if (className) node.className = className;
    if (text != null) node.textContent = text;
    return node;
}

function icon(name) {
    const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
    const use = document.createElementNS(svg.namespaceURI, 'use');
    use.setAttribute('href', '#' + name);
    svg.setAttribute('aria-hidden', 'true');
    svg.append(use);
    return svg;
}

async function request(path, body, method = 'POST') {
    const options = body ? {
        method, headers: {'Content-Type':'application/json', 'X-Haus':'web'},
        body:JSON.stringify(body), keepalive:method === 'PUT'
    } : {};
    if (method === 'PUT' && typeof AbortSignal.timeout === 'function') options.signal = AbortSignal.timeout(8000);
    const res = await fetch(path, options);
    if (!res.ok) throw Object.assign(new Error('Request failed'), {status:res.status});
    return res.status === 204 ? null : res.json();
}

function showLibrary(visible) {
    $('welcome').hidden = visible;
    for (const id of ['library','searchBox','refresh']) $(id).hidden = !visible;
    if (!visible) {
        titles = [];
        category = 'all';
        $('search').value = '';
        $('grid').replaceChildren();
        $('filters').replaceChildren();
        $('backdrop').replaceChildren();
        $('start').onclick = $('restart').onclick = null;
        for (const id of ['title','meta','summary','count']) $(id).textContent = '';
    }
}

function stopWaiting(message = requestHint) {
    clearTimeout(poll);
    pendingName = '';
    $('waiting').hidden = true;
    $('request').hidden = false;
    $('instructions').textContent = message;
}

async function connect() {
    if (connecting || !pendingName) return;
    if (Date.now() >= deadline) return stopWaiting('The request expired. Connect again to retry.');
    connecting = true;
    $('connect').disabled = true;
    try {
        const {state} = await request('connect', {name:pendingName});
        if (!pendingName) return;
        if (state === 'allowed') {
            stopWaiting();
            await refresh();
        } else if (state === 'setup') {
            stopWaiting('Set up the server password in Dashboard first, then connect here.');
        } else if (state === 'denied') {
            stopWaiting('Access was denied. Ask the administrator before trying again.');
        } else {
            $('request').hidden = true;
            $('waiting').hidden = false;
            $('instructions').textContent = 'Waiting for approval. Ask the administrator to approve “Web · ' + pendingName + '” in the dashboard within five minutes.';
            poll = setTimeout(connect, 2500);
        }
    } catch {
        stopWaiting('Could not reach the server. Check your connection and try again.');
    } finally {
        connecting = false;
        $('connect').disabled = false;
    }
}

let deadline;
$('request').onsubmit = event => {
    event.preventDefault();
    pendingName = $('name').value.trim();
    if (!pendingName) return $('name').focus();
    deadline = Date.now() + 300000;
    connect();
};
$('cancel').onclick = () => {
    const name = pendingName;
    stopWaiting();
    request('connect', {name, cancel:true}).catch(() => {
        $('notice').textContent = 'Could not cancel the request. It expires in five minutes.';
    });
};
$('forget').onclick = async () => {
    if (!confirm('Forget this browser? You’ll need to connect again to open the library.')) return;
    try {
        await request('forget', {});
        location.reload();
    } catch { $('notice').textContent = 'Could not forget this browser. Try again.'; }
};

async function refresh() {
    if (loading || player || pendingName) return;
    loading = true;
    $('refresh').disabled = true;
    try {
        const result = await request('api/library');
        if (player) return;
        titles = result.sort((a,b) => a.Title.localeCompare(b.Title, undefined, {numeric:true, sensitivity:'base'}));
        $('notice').textContent = '';
        showLibrary(true);
        buildFilters();
        render();
    } catch (error) {
        if (error.status === 403) {
            const expired = !$('library').hidden;
            showLibrary(false);
            $('notice').textContent = '';
            stopWaiting(expired ? 'Library access ended. Connect again to request access.' : requestHint);
        } else {
            $('notice').textContent = 'Library unavailable. Check the server and refresh.';
            $('refresh').hidden = false;
        }
    } finally {
        $('refresh').disabled = loading = false;
    }
}
$('refresh').onclick = refresh;
document.addEventListener('visibilitychange', () => {
    if (document.hidden) {
        if (player) save(player);
    } else if (!$('library').hidden && !player) refresh();
});
window.addEventListener('pageshow', e => { if (e.persisted) refresh(); });

function buildFilters() {
    const categories = [...new Set(titles.map(t => t.Category).filter(Boolean))].sort();
    const filters = [['all','All'], ['recent','Recent'], ...categories.map(c => ['folder:'+c,c])];
    if (!filters.some(([key]) => key === category)) category = 'all';
    $('filters').replaceChildren(...filters.map(([key,label]) => {
        const button = element('button');
        if (key === 'recent') button.append(icon('clock'));
        button.append(label);
        button.setAttribute('aria-pressed', key === category);
        button.onclick = () => {
            category = key;
            shown = limit;
            for (const other of $('filters').children) other.setAttribute('aria-pressed', other === button);
            render();
        };
        return button;
    }));
}

const time = ms => {
    const s = Math.floor(ms/1000), h = Math.floor(s/3600);
    const pad = n => String(n).padStart(2,'0');
    return (h ? h + ':' + pad(Math.floor(s/60)%60) : Math.floor(s/60)) + ':' + pad(s%60);
};
const details = item => [...new Set([item.Artist,item.Album,item.Year,item.Category].filter(Boolean))].join(' · ');
const unfinished = t => t.Position > 0 && t.Position < t.Duration;
function artwork(box, item, lazy = false) {
    if (box.id !== 'backdrop') box.append(icon(item.Audio ? 'music' : 'film'));
    if (!item.Art) return;
    const img = element('img');
    img.alt = '';
    if (lazy) img.loading = 'lazy';
    img.onerror = () => img.remove();
    img.src = 'api/art/' + item.ID + '?v=' + item.Version;
    box.append(img);
}

function spotlight(item) {
    $('spotlight').hidden = !item;
    if (!item) return;
    $('backdrop').replaceChildren();
    artwork($('backdrop'),item);
    $('featuredLabel').textContent = unfinished(item) ? 'Continue playing' : 'Featured';
    $('title').textContent = item.Title;
    $('meta').textContent = details(item);
    $('summary').textContent = item.Overview || '';
    $('start').lastElementChild.textContent = unfinished(item) ? 'Resume at '+time(item.Position) : 'Play';
    $('restart').hidden = !unfinished(item);
    $('start').onclick = () => openPlayer(item);
    $('restart').onclick = () => openPlayer(item,true);
}

function card(item) {
    const button = element('button','card');
    button.dataset.id = item.ID;
    button.title = item.Title;
    const box = element('span','cover');
    artwork(box,item,true);
    box.append(element('span','badge',item.Duration ? time(item.Duration) : item.Format.toUpperCase()));
    if (unfinished(item)) {
        const progress = element('progress');
        progress.max = item.Duration;
        progress.value = item.Position;
        progress.setAttribute('aria-hidden', 'true');
        button.setAttribute('aria-label', item.Title + ', ' + details(item) + ', resume at ' + time(item.Position));
        box.append(progress);
    }
    button.append(box, element('strong','',item.Title), element('small','',details(item)));
    button.onclick = () => openPlayer(item);
    return button;
}

function render() {
    const query = $('search').value.trim().toLowerCase();
    const recent = titles.filter(unfinished).sort((a,b) => b.Updated - a.Updated);
    spotlight(!query && category === 'all' && (recent[0] || titles.find(t => t.Art) || titles[0]));
    let list = category === 'recent' ? recent : titles;
    if (category.startsWith('folder:')) list = list.filter(t => t.Category === category.slice(7));
    if (query) list = list.filter(t =>
        [t.Title,t.FileTitle,t.Folder,t.Artist,t.Album,t.Year,t.Genre,t.Category].join(' ').toLowerCase().includes(query));
    $('count').textContent = list.length.toLocaleString() + (list.length === 1 ? ' title' : ' titles');
    $('empty').hidden = list.length > 0;
    $('empty').textContent = !titles.length ? 'No media found. Check your server folders and refresh.' :
        query ? 'No matches. Try another title or artist.' : 'Unfinished titles will appear here.';
    const focused = document.activeElement?.dataset.id;
    const cards = list.slice(0,shown).map(card);
    $('grid').replaceChildren(...cards);
    if (focused) (cards.find(b => b.dataset.id === focused) || $('search')).focus({preventScroll:true});
    $('more').hidden = shown >= list.length;
}
$('more').onclick = () => { shown += limit; render(); };
$('search').oninput = () => { shown = limit; render(); };

// Serialize writes per player. A stale browser must never overwrite a newer bookmark.
async function save(p) {
    if (!p.ready || p.blocked || p.media.error || (p.media.seeking && !p.closing)) return;
    const duration = Math.round(p.media.duration*1000);
    if (!Number.isFinite(duration) || duration <= 0) return;
    const position = p.media.ended ? 0 : Math.min(duration,Math.round(p.media.currentTime*1000));
    p.next = {Position:position, Duration:duration};
    if (p.saving) return p.saving;
    p.saving = (async () => {
        while (p.next && !p.blocked) {
            const next = p.next;
            p.next = null;
            if (p.saved === next.Position) continue;
            try {
                const mark = await request('api/progress/' + p.item.ID, {...next, Version:p.item.Version}, 'PUT');
                Object.assign(p.item,mark);
                p.saved = mark.Position;
                if (p.warning) $('status').textContent = p.warning = '';
            } catch (error) {
                p.blocked = error.status === 409 || error.status === 403;
                p.warning = error.status === 409 ? 'Playback changed on another device. Reopen this title to sync.' :
                    error.status === 403 ? 'Access ended. Reconnect to the library.' : 'Could not save progress. Check your connection.';
                $('status').textContent = p.warning;
                if (p.blocked) p.media.pause();
            }
        }
    })();
    try { await p.saving; } finally { p.saving = null; }
}

function tryPlay(p) {
    p.media.play().catch(error => {
        if (player === p && error.name === 'NotAllowedError') $('status').textContent = 'Press Play to begin.';
    });
}

async function openPlayer(item, restart = false) {
    if (player) return;
    const media = element(item.Audio ? 'audio' : 'video');
    const p = player = {item,media,ready:false,blocked:false,closing:false};
    $('now').textContent = item.Title;
    $('byline').textContent = details(item);
    $('status').textContent = 'Loading…';
    $('stage').replaceChildren();
    $('player').showModal();
    $('toggle').textContent = 'Play';
    for (const b of document.querySelectorAll('.transport button')) b.disabled = true;
    try {
        const latest = await request('api/library/' + item.ID);
        if (player !== p || p.closing) return;
        Object.assign(item,latest);
    } catch (error) {
        p.blocked = error.status === 403;
        $('status').textContent = p.blocked ? 'Access ended. Close the player to reconnect.' : 'Could not open this title. Refresh the library and try again.';
        return;
    }
    if (item.Audio) {
        const album = element('div','album');
        artwork(album,item);
        $('stage').append(album);
    }
    media.controls = true;
    media.playsInline = true;
    $('stage').append(media);
    media.onloadedmetadata = () => {
        if (player !== p || p.closing) return;
        if (!restart && item.Position > 0 && item.Position/1000 < media.duration) media.currentTime = item.Position/1000;
        p.saved = item.Position;
        p.ready = true;
        $('status').textContent = '';
        for (const b of document.querySelectorAll('.transport button')) b.disabled = false;
        tryPlay(p);
    };
    media.onerror = () => {
        $('status').textContent = 'Unable to play this ' + item.Format.toUpperCase() + ' file. Check the server connection or try the Android app for wider codec support.';
    };
    media.onplay = () => {
        $('toggle').textContent = 'Pause';
        if (!p.warning) $('status').textContent = '';
    };
    media.onpause = () => {
        $('toggle').textContent = 'Play';
        if (!p.closing) save(p);
    };
    media.onseeked = () => { if (!p.closing && media.paused) save(p); };
    media.onended = () => save(p);
    media.src = 'api/media/' + item.ID;
    p.timer = setInterval(() => { if (!media.paused) save(p); },5000);
}

async function closePlayer() {
    const p = player;
    if (!p || p.closing) return;
    p.closing = true;
    clearInterval(p.timer);
    p.media.pause();
    await save(p);
    p.media.onpause = p.media.onerror = p.media.onended = null;
    p.media.removeAttribute('src');
    p.media.load();
    $('stage').replaceChildren();
    $('player').close();
    player = null;
    if (p.blocked) await refresh();
    else render();
    if (!$('library').hidden) $('notice').textContent = p.warning || '';
}

$('player').oncancel = event => { event.preventDefault(); closePlayer(); };
$('close').onclick = closePlayer;
$('toggle').onclick = () => player.media.paused ? tryPlay(player) : player.media.pause();
$('back').onclick = () => { player.media.currentTime = Math.max(0, player.media.currentTime - 10); };
$('forward').onclick = () => { player.media.currentTime = Math.min(player.media.duration, player.media.currentTime + 30); };
$('begin').onclick = () => { player.media.currentTime = 0; tryPlay(player); };
window.addEventListener('pagehide', () => { if (player) save(player); });
refresh();
