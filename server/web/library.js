'use strict';
const $ = id => document.getElementById(id);
const host = location.host;
const requestHint = 'Choose a name you’ll recognize in the server dashboard.';
const limit = 48;
let titles = [], category = 'all', shown = limit, player = null, poll = null;
let collectionKey = null, selectedSeason = null;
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
        collectionKey = selectedSeason = null;
        $('search').value = '';
        $('grid').replaceChildren();
        $('filters').replaceChildren();
        $('foldersFilter').hidden = true;
        $('folders').replaceChildren();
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
    const filters = [['all','All'], ['recent','Continue watching'], ['type:movies','Movies'], ['type:shows','Shows'], ['type:music','Music']];
    if (!filters.some(([key]) => key === category) && !categories.some(c => 'folder:'+c === category)) category = 'all';
    $('filters').replaceChildren(...filters.map(([key,label]) => {
        const button = element('button');
        button.dataset.filter = key;
        if (key === 'recent') button.append(icon('clock'));
        button.append(label);
        button.onclick = () => chooseFilter(key);
        return button;
    }));
    const placeholder = element('option', '', 'Choose a folder');
    placeholder.value = '';
    $('folders').replaceChildren(placeholder, ...categories.map(c => {
        const option = element('option', '', c);
        option.value = 'folder:'+c;
        return option;
    }));
    $('foldersFilter').hidden = !categories.length;
    updateFilterSelection();
}

function updateFilterSelection() {
    for (const button of $('filters').children) button.setAttribute('aria-pressed', button.dataset.filter === category);
    $('folders').value = category.startsWith('folder:') ? category : '';
}

function chooseFilter(key) {
    category = key || 'all';
    collectionKey = selectedSeason = null;
    shown = limit;
    updateFilterSelection();
    render();
}
$('folders').onchange = event => chooseFilter(event.target.value);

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

const collator = new Intl.Collator(undefined, {numeric:true, sensitivity:'base'});
const alpha = name => {
    const first = [...name.trim().normalize('NFD')][0] || '';
    return /^\p{L}$/u.test(first) ? first.toLocaleUpperCase() : '#';
};
const compareNames = (a,b) => {
    const x = alpha(a), y = alpha(b);
    if (x !== y) return x === '#' ? 1 : y === '#' ? -1 : collator.compare(x,y) || x.localeCompare(y);
    return collator.compare(a,b);
};
function collectionId(item) {
    const parts = (item.Folder || '').split('/').filter(Boolean);
    if (!parts.length) return null;
    let kind, name;
    if (!item.Audio && item.ShowTitle) {
        kind = 'series';
        name = item.ShowTitle;
        if (/^(season[ ._-]*[0-9]+|specials)$/i.test(parts[parts.length-1])) parts.pop();
    } else if (item.Audio && item.Artist && item.Album) {
        kind = 'album';
        name = item.Artist + '\0' + item.Album;
        if (/^(disc|disk|cd)[ ._-]*[0-9]+$/i.test(parts[parts.length-1])) parts.pop();
    } else return null;
    const category = !parts.length && (item.Category || '').toLowerCase() === (item.Folder || '').toLowerCase() ? '' : item.Category || '';
    if (!parts.length && category) return null;
    return [kind,category,parts.join('/'),name].join('\0').toLowerCase();
}
function rootEntries(list, grouped) {
    if (!grouped) return list.map(item => ({kind:'media',name:item.Title,item}));
    const groups = new Map(), entries = [];
    for (const item of list) {
        const key = collectionId(item);
        if (!key) { entries.push({kind:'media',name:item.Title,item}); continue; }
        let group = groups.get(key);
        if (!group) {
            group = {kind:item.Audio?'album':'series',key,name:item.Audio?item.Album:item.ShowTitle,items:[]};
            groups.set(key,group);
            entries.push(group);
        }
        group.items.push(item);
    }
    return entries.sort((a,b) => compareNames(a.name,b.name) || (a.key || a.item.ID).localeCompare(b.key || b.item.ID));
}
const number = value => /^\d+$/.test(value || '') ? Number(value) : Number.MAX_SAFE_INTEGER;
const seasonKey = value => /^\d+$/.test(value || '') ? value.replace(/^0+(?=\d)/, '') : value;
const disc = item => Number((/(?:^|\/)(?:disc|disk|cd)[ ._-]*([0-9]+)$/i.exec(item.Folder || '') || [])[1] || 0);
function collectionEntries(group) {
    const media = item => ({kind:'media',name:item.Title,item});
    if (group.kind === 'album') {
        return [...group.items].sort((a,b) => disc(a)-disc(b) || number((a.Track || '').split('/')[0])-number((b.Track || '').split('/')[0]) || compareNames(a.Title,b.Title)).map(media);
    }
    if (selectedSeason !== null) {
        return group.items.filter(item => seasonKey(item.Season) === selectedSeason).sort((a,b) => number(a.Episode)-number(b.Episode) || compareNames(a.Title,b.Title)).map(media);
    }
    const seasons = new Map(), unseasoned = [];
    for (const item of group.items) {
        if (!item.Season) { unseasoned.push(item); continue; }
        const key = seasonKey(item.Season);
        if (!seasons.has(key)) seasons.set(key,[]);
        seasons.get(key).push(item);
    }
    return [...seasons].sort((a,b) => number(a[0])-number(b[0]) || collator.compare(a[0],b[0]))
        .map(([season,items]) => ({kind:'season',name:'Season '+season,season,items}))
        .concat(unseasoned.sort((a,b) => compareNames(a.Title,b.Title)).map(media));
}
function collectionCard(entry) {
    const button = element('button','card');
    const box = element('span','cover');
    artwork(box,entry.items[0],true);
    const label = entry.kind === 'series' ? 'Series' : entry.kind === 'album' ? 'Album' : 'Season';
    box.append(element('span','badge',label));
    button.append(box,element('strong','',entry.name),element('small','',entry.kind === 'album' ? entry.items[0].Artist : label));
    button.onclick = () => {
        if (entry.kind === 'season') selectedSeason = entry.season;
        else collectionKey = entry.key;
        shown = limit;
        render();
        $('browseBack').focus();
    };
    return button;
}

function render() {
    const query = $('search').value.trim().toLowerCase();
    const recent = titles.filter(unfinished).sort((a,b) => b.Updated - a.Updated);
    spotlight(!query && category === 'all' && !collectionKey && (recent[0] || titles.find(t => t.Art) || titles[0]));
    let list = category === 'recent' ? recent : titles;
    if (category.startsWith('folder:')) list = list.filter(t => t.Category === category.slice(7));
    if (category === 'type:movies') list = list.filter(t => !t.Audio && t.Kind !== 'episodedetails' && !t.ShowTitle);
    if (category === 'type:shows') list = list.filter(t => !t.Audio && (t.Kind === 'episodedetails' || !!t.ShowTitle));
    if (category === 'type:music') list = list.filter(t => t.Audio);
    if (query) list = list.filter(t =>
        [t.Title,t.FileTitle,t.Folder,t.Artist,t.Album,t.Year,t.Genre,t.Category,t.ShowTitle,t.Season,t.Episode].join(' ').toLowerCase().includes(query));
    if (category !== 'recent') list = [...list].sort((a,b) => compareNames(a.Title,b.Title) || a.ID.localeCompare(b.ID));
    const roots = rootEntries(list,!query && category !== 'recent');
    const collection = roots.find(entry => entry.key === collectionKey);
    if (!collection) collectionKey = selectedSeason = null;
    const entries = collection ? collectionEntries(collection) : roots;
    $('browsePath').hidden = !collection;
    $('browseTitle').textContent = collection ? collection.name + (selectedSeason !== null ? ' · Season '+selectedSeason : '') : '';
    const count = collection ? collection.items.filter(t => selectedSeason === null || seasonKey(t.Season) === selectedSeason).length : list.length;
    $('count').textContent = count.toLocaleString() + (count === 1 ? ' title' : ' titles');
    $('empty').hidden = entries.length > 0;
    $('empty').textContent = !titles.length ? 'No media found. Check your server folders and refresh.' :
        query ? 'No matches. Try another title or artist.' : 'Unfinished titles will appear here.';
    const focused = document.activeElement?.dataset.id;
    const cards = [], nodes = [];
    let previous = null;
    for (const entry of entries.slice(0,shown)) {
        if (!collection && category !== 'recent') {
            const letter = alpha(entry.name);
            if (letter !== previous) nodes.push(element('h3','letter-heading',letter));
            previous = letter;
        }
        const button = entry.kind === 'media' ? card(entry.item) : collectionCard(entry);
        cards.push(button);
        nodes.push(button);
    }
    $('grid').replaceChildren(...nodes);
    if (focused) (cards.find(b => b.dataset.id === focused) || $('search')).focus({preventScroll:true});
    $('more').hidden = shown >= entries.length;
}
$('more').onclick = () => { shown += limit; render(); };
$('search').oninput = () => { collectionKey = selectedSeason = null; shown = limit; render(); };
$('browseBack').onclick = () => {
    if (selectedSeason !== null) selectedSeason = null;
    else collectionKey = null;
    shown = limit;
    render();
    if (!$('browsePath').hidden) $('browseBack').focus();
    else $('search').focus();
};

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
