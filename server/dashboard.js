'use strict';
const el = id => document.getElementById(id);
let setup=false, allLANDevicesAllowed=false, busy=false, signedIn=false;

function showLogin(first) {
    setup=first;
    signedIn=false;
    el('locked').hidden=false;
    el('dashboard').hidden=true;
    el('heading').textContent=first?'Set up Haus Media':'Welcome back';
    el('intro').textContent=first?'Create a unique password of at least 12 characters. You’ll use it to approve devices and manage your library.':location.hash==='#metadata'?'Sign in as an administrator to open Library Manager.':'Sign in to manage your library and devices.';
    el('password').autocomplete=first?'new-password':'current-password';
    el('repeat').hidden=!first;
    el('confirm').required=first;
    el('submit').textContent=first?'Create password':'Sign in';
    el('auth').reset();
}

function renderList(target,list,actions,empty) {
    const box=el(target);
    const fingerprint=JSON.stringify(list);
    if (box.dataset.snapshot===fingerprint) return;
    box.dataset.snapshot=fingerprint;
    box.replaceChildren();
    if (!Object.keys(list).length) {
        const hint=document.createElement('p');
        hint.textContent=empty;
        box.append(hint);
    }
    for (const [id,item] of Object.entries(list).sort((a,b)=>b[1].Seen.localeCompare(a[1].Seen))) {
        const row=document.createElement('div'),info=document.createElement('div');
        row.className='row';
        const title=document.createElement('b'),detail=document.createElement('small');
        title.textContent=item.Name;
        detail.textContent=item.Address+' · '+(target==='pending'?'Requested ':'Last seen ')+new Date(item.Seen).toLocaleString();
        info.append(title,detail);
        const buttons=document.createElement('div');
        buttons.className='line';
        for (const action of actions) {
            const b=document.createElement('button');
            b.textContent=action[0].toUpperCase()+action.slice(1);
            if (action!=='approve') b.className='secondary';
            b.onclick=()=>{
                if (action==='revoke'&&!confirm('Revoke access for '+item.Name+'?'+(allLANDevicesAllowed?' This device can reconnect as a guest while all LAN devices are allowed.':''))) return;
                update(action,{id});
            };
            buttons.append(b);
        }
        row.append(info,buttons);
        box.append(row);
    }
}

function render(data) {
    signedIn=true;
    el('dashboard').hidden=false;
    el('locked').hidden=true;
    el('online').textContent='Online';
    el('server').textContent=data.server;
    el('address').textContent=data.address;
    for (const key of ['video','audio']) el(key).textContent=data[key].toLocaleString();
    el('total').textContent=(data.video+data.audio).toLocaleString();
    allLANDevicesAllowed=data.allLANDevicesAllowed;
    el('modeTitle').textContent=allLANDevicesAllowed?'All LAN devices allowed':'Approve device';
    el('description').textContent=allLANDevicesAllowed?'Anyone on this network can browse, stream and change shared library settings. Switching back blocks guest access.':'Choose this server in the app, then approve its request below. Approved devices stay connected.';
    el('switch').textContent=allLANDevicesAllowed?'Require approval':'Allow all LAN devices';
    el('guestGroup').hidden=!allLANDevicesAllowed;
    renderList('pending',data.pending,['approve','deny'],'No pending requests.');
    renderList('approved',data.devices,['revoke'],'No approved devices yet.');
    renderList('guests',data.guests,[],'No recent guests.');
}

async function api(action,body={}) {
    return fetch('/admin/'+action,{method:'POST',headers:{'Content-Type':'application/json','X-Haus':'dashboard'},
        body:JSON.stringify(body),redirect:'error',signal:AbortSignal.timeout(8000)});
}

async function update(action='status',body={}) {
    if (busy) {
        if (action!=='status') setTimeout(()=>update(action,body),250);
        return;
    }
    busy=true;
    el('submit').disabled=true;
    try {
        const res=await api(action,body);
        el('error').textContent='';
        if (res.status===401) {
            showLogin(false);
            if (action==='login') el('error').textContent='Incorrect password. Try again.';
            return;
        }
        if (res.status===429) throw Error('Too many attempts. Wait a minute before trying again.');
        if (res.status===409) throw Error('This request changed. Reload the page to check its status.');
        if (res.status===400) throw Error('Use at least 12 characters and at most 256 bytes.');
        if (!res.ok) throw Error('Could not save changes. Check server access and try again.');
        if (action==='logout') return showLogin(false);
        if (res.status===204) el('auth').reset();
        const result=res.status===204?await api('status'):res;
        if (!result.ok) return showLogin(false);
        const data=await result.json();
        if (data.setup) showLogin(true);
        else if (location.hash==='#metadata') location.replace('/metadata/');
        else render(data);
    } catch (e) {
        el('error').textContent=e.name==='Error'?e.message:'Server unavailable. Check your connection and reload.';
        if (signedIn) el('online').textContent='Check server';
    } finally {
        busy=false;
        el('submit').disabled=false;
    }
}
el('auth').onsubmit=e=>{
    e.preventDefault();
    const password=el('password').value;
    if (setup&&password!==el('confirm').value) {
        el('error').textContent='Passwords do not match.';
        return;
    }
    update(setup?'setup':'login',{password});
};
el('switch').onclick=()=>{
    if (allLANDevicesAllowed||confirm('Allow all devices on your local network to browse and stream media, update shared progress and change metadata settings without approval?')) update(allLANDevicesAllowed?'restrict':'allow-all-lan-devices');
};
el('logout').onclick=()=>update('logout');
update();
setInterval(()=>{if(signedIn&&!document.hidden)update();},3000);
document.addEventListener('visibilitychange',()=>{if(signedIn&&!document.hidden)update();});
