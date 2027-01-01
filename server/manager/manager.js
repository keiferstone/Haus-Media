'use strict';
const $ = id => document.getElementById(id);
const names = {title:'Title',artist:'Artist',album:'Album',track:'Track',year:'Year',genre:'Genre',director:'Director',plot:'Overview',showtitle:'Series',season:'Season',episode:'Episode'};
const kinds = {movie:'Movie',song:'Audio',episodedetails:'Episode'};
const selected = new Map();
const pageSize=25;
const query=()=>({Search:$('search').value,Kind:$('kind').value,Filter:$('filter').value});
let state, page=0, seq=0, timer, edits=[], writing=false;
const node=(tag,text,cls)=>{
    const n=document.createElement(tag);
    if (text!=null) n.textContent=text;
    if (cls) n.className=cls;
    return n;
};
const fmt=n=>n.toLocaleString();
const path=v=>[v.Folder,v.File].filter(Boolean).join('/');
const writable=()=>state.Write && state.Enabled;
const plural=n=>n===1?'file':'files';
for (const issue of ['Check NFO','Check shared NFO','Complex fields','Conflicting tags','NFO mismatch','Missing artwork',...['title','year','artist','album','track','showtitle','season','episode'].map(k=>'Missing '+k)]) {
    $('filter').add(new Option(issue.replace('showtitle','series'),issue));
}
async function api(action,body={}) {
    const r=await fetch('/admin/metadata/'+action,{method:'POST',headers:{'X-Haus':'dashboard','Content-Type':'application/json'},body:JSON.stringify(body),redirect:'error'});
    if (r.status===401) {location.replace('/#metadata');throw Error('Sign in to continue.')}
    if (r.status===403) throw Error('The server is read-only. Export the NFO instead.');
    if (r.status===409) throw Error('The files or settings changed. Scan again and review.');
    if (!r.ok) throw Error('The server could not complete this request. Refresh and try again.');
    return action==='export'?r.blob():r.status===204||r.status===202?null:r.json();
}
function resume(){
    if (selected.size || $('editor').open || $('confirm').open) timer=setTimeout(resume,2500);
    else load();
}
function pending(value){
    $('rows').inert=value;
    $('clear').disabled=value;
    $('all').disabled=$('review').disabled=$('prev').disabled=$('next').disabled=value;
}
async function load(reset=false, paging=false) {
    if (reset) {page=0;selected.clear();}
    clearTimeout(timer);
    clearTimeout(debounce);
    if(reset || paging) pending(true);
    const ticket=++seq;
    try {
        const data=await api('list',{...query(),Page:page});
        if (ticket!==seq) return;
        if ((!paging && selected.size) || $('editor').open || $('confirm').open) {
            timer=setTimeout(resume,2500);
            return;
        }
        pending(false);
        state=data;
        page=data.Page;
        $('content').hidden=$('scan').hidden=false;
        $('error').textContent=data.ScanError;
        $('status').textContent=data.Busy?'Analyzing local files…':'Review local tags and write corrections to NFO sidecars.';
        $('mode').textContent=!data.Write?'Read-only · Export NFO files or start the server with -write-nfo to save here.':
            !data.Enabled?'Read-only · Enable “Read embedded tags and NFO files” in Library metadata to save.':'Editing enabled · Only NFO files will change.';
        $('progress').textContent=fmt(data.Ready)+' of '+fmt(data.Total)+' analyzed'+(data.Busy?' · '+fmt(data.Processed)+' checked this pass':'');
        $('scan').disabled=data.Busy;
        for (const key of ['Total','Flagged','Fixable','Existing']) $(key).textContent=fmt(data[key]);
        for (const b of $('stats').children) b.setAttribute('aria-pressed',b.dataset.key===$('filter').value);
        render();
        if (data.Busy) timer=setTimeout(resume,2500);
    } catch(e) {if(ticket===seq){$('error').textContent=e.message;$('scan').disabled=false;}}
}
function selection() {
    const n=selected.size, total=state.Eligible;
    $('all').disabled=!total && !n;
    $('all').checked=n>0 && n===total;
    $('all').indeterminate=n>0 && !$('all').checked;
    $('all').setAttribute('aria-label','Select all '+fmt(total)+' eligible files across all pages');
    const excluded=state.Matches-total;
    $('count').textContent=(n?fmt(n)+' of '+fmt(total)+' selected':'Select all '+fmt(total)+' '+plural(total))+
        (excluded?' · '+fmt(excluded)+' blocked':'');
    $('review').disabled=!n;
    $('clear').hidden=!n;
}
function render() {
    $('rows').replaceChildren();
    for (const v of state.Rows) {
        const row=node('div',null,'row'), info=node('div'), tags=node('div',null,'tags');
        const box=node('input');
        box.type='checkbox';
        box.setAttribute('aria-label','Select '+v.File);
        box.disabled=!!v.Problem;
        box.checked=selected.has(v.ID);
        box.onchange=()=>{if(box.checked)selected.set(v.ID,v);else selected.delete(v.ID);selection();};
        info.append(node('b',v.Values.title||v.File),node('small',path(v)),node('small',kinds[v.Kind]+' · '+(v.Exists?'NFO present':'No title NFO')));
        const issues=v.Issues||[];
        for (const label of issues.slice(0,2)) tags.append(node('span',label.replace('showtitle','series'),'tag'+(label.startsWith('Check')||label==='NFO mismatch'?' warn':'')));
        if (issues.length>2) tags.append(node('span','+'+(issues.length-2),'tag'));
        if (!issues.length) tags.append(node('span','No issues','tag'));
        const edit=node('button',v.Problem?'View':'Edit','quiet');
        edit.setAttribute('aria-label',edit.textContent+' '+v.File);
        edit.onclick=()=>openEditor(v);
        row.append(box,info,tags,edit);
        $('rows').append(row);
    }
    if (!state.Rows.length) $('rows').append(node('p',state.Busy?'Waiting for indexed titles…':state.Total?'No matches. Try a different filter.':'No media found in the configured folders.','empty'));
    $('prev').disabled=!page;
    $('next').disabled=(page+1)*pageSize>=state.Matches;
    $('page').textContent=(page+1)+' / '+Math.max(1,Math.ceil(state.Matches/pageSize));
    selection();
}
$('scan').onclick=async()=>{
    $('scan').disabled=true;
    try{await api('scan');await load(true);}catch(e){$('error').textContent=e.message;$('scan').disabled=false;}
};
for (const b of $('stats').children) b.onclick=()=>{$('filter').value=b.dataset.key;load(true);};
for (const key of ['filter','kind']) $(key).onchange=()=>load(true);
let debounce;
$('search').oninput=()=>{
    ++seq;
    selected.clear();
    clearTimeout(timer);
    clearTimeout(debounce);
    pending(true);
    debounce=setTimeout(()=>load(true),200);
};
$('prev').onclick=()=>{page--;load(false,true);};
$('next').onclick=()=>{page++;load(false,true);};
$('clear').onclick=()=>{selected.clear();render();};
$('all').onchange=async()=>{
    if (!$('all').checked) {
        selected.clear();
        render();
        return;
    }
    const ticket=++seq;
    clearTimeout(timer);
    pending(true);
    $('count').textContent='Selecting all matching files…';
    try {
        const files=await api('select',query());
        if(ticket!==seq)return;
        selected.clear();
        for(const file of files) selected.set(file.ID,file);
        await load(false,true);
    }catch(e){
        if(ticket!==seq)return;
        $('error').textContent=e.message;
        pending(false);
        render();
    }
};
function patch(v,changes) {return {ID:v.ID,Revision:v.Revision,Changes:changes};}
function openEditor(v){
    $('fields').replaceChildren();
    $('editTitle').textContent=v.Problem?'Inspect metadata':'Edit metadata';
    $('file').textContent=path(v);
    $('warning').textContent=[v.Problem,...(v.Issues||[])].filter(Boolean).join(' · ').replace('showtitle','series');
    $('preview').hidden=!!v.Problem;
    const controls={};
    for (const key of v.Fields) {
        const group=node('div'),label=node('label',names[key]),input=node(key==='plot'?'textarea':'input');
        if (key==='plot'||key==='title') group.className='wide';
        input.id='field-'+key;
        label.htmlFor=input.id;
        input.maxLength=key==='plot'?600:200;
        input.value=v.Values[key]||'';
        input.defaultValue=input.value;
        const locked=(v.Locked||[]).includes(key);
        input.disabled=!!v.Problem||locked;
        group.append(label,input,node('small',locked?'Complex XML · edit in original file':v.Sources[key]||'No saved value'));
        if(v.Conflicts[key]) group.append(node('small',v.Conflicts[key],'warning'));
        const suggestion=v.Suggested[key];
        if(suggestion && !input.disabled){
            const use=node('button','Use “'+suggestion.Value+'” · '+suggestion.Confidence+' confidence','quiet');
            use.type='button';
            use.onclick=()=>{input.value=suggestion.Value;input.focus();};
            group.append(use);
        }
        controls[key]=input;
        $('fields').append(group);
    }
    $('editForm').onsubmit=e=>{
        e.preventDefault();
        if (v.Problem) return;
        const changes={};
        for(const [key,input] of Object.entries(controls)){
            if(input.disabled)continue;
            const value=input.value.trim();
            if(input.value===input.defaultValue || value===(v.Values[key]||''))continue;
            if(!value){$('warning').textContent='Enter a replacement value. Clearing existing metadata is disabled.';input.focus();return;}
            changes[key]=value;
        }
        review([v],[patch(v,changes)]);
    };
    $('editor').showModal();
}
$('review').onclick=()=>{
    const files=[...selected.values()];
    review(files,files.map(v=>patch(v,Object.fromEntries(Object.entries(v.Suggested).map(([k,s])=>[k,s.Value])))));
};

let reviewFiles, results, summaryPage, showingResults;
const changed=e=>Object.keys(e.Changes).length || !reviewFiles.get(e.ID).Exists;
function showSummary(index){
    summaryPage=index;
    $('summary').replaceChildren();
    const start=index*pageSize;
    for(const result of results.slice(start,start+pageSize)){
        const v=reviewFiles.get(result.ID);
        const card=node('div',null,'summary');
        card.append(node('b',path(v)));
        if(showingResults) card.append(node('p',result.Error||'Saved '+v.Target,result.Error?'warning':''));
        else {
            card.append(node('small',(v.Exists?'Update ':'Create ')+v.Target));
            if(result.Error) card.append(node('p',result.Error,'warning'));
            else {
                const keys=Object.keys(result.After||{});
                if(!keys.length)card.append(node('small','No changes · export existing NFO'));
                for(const k of keys){
                    const line=node('div',null,'change');
                    const suggestion=v.Suggested[k];
                    const confidence=suggestion?.Value===result.After[k]?' · '+suggestion.Confidence:'';
                    line.append(node('small',names[k]+confidence),node('span',result.Before[k]||'—'),node('span','→'),node('span',result.After[k]));
                    card.append(line);
                }
            }
        }
        $('summary').append(card);
    }
    $('summaryPages').hidden=results.length<=pageSize;
    $('summaryPrev').disabled=!index;
    $('summaryNext').disabled=start+pageSize>=results.length;
    $('summaryPage').textContent=(index+1)+' / '+Math.ceil(results.length/pageSize);
    $('confirm').scrollTop=0;
}
$('summaryPrev').onclick=()=>showSummary(summaryPage-1);
$('summaryNext').onclick=()=>showSummary(summaryPage+1);

async function review(files,batch) {
    reviewFiles=new Map(files.map(v=>[v.ID,v]));
    edits=batch;
    results=[];
    showingResults=false;
    $('summary').replaceChildren();
    $('confirmTitle').textContent='Review changes';
    $('back').textContent='Back';
    $('result').textContent='';
    $('summaryPages').hidden=$('save').hidden=$('export').hidden=true;
    $('confirm').showModal();
    try{
        for(let i=0;i<batch.length;i+=pageSize){
            $('hint').textContent='Checking files… '+fmt(i)+' of '+fmt(batch.length);
            const part=await api('preview',{Edits:batch.slice(i,i+pageSize)});
            if(edits!==batch||!$('confirm').open)return;
            results.push(...part);
        }
        edits=batch.filter((e,i)=>!results[i].Error);
        const n=edits.length, saveCount=edits.filter(changed).length;
        $('hint').textContent=fmt(n)+' '+plural(n)+' ready'+(n<batch.length?' · '+fmt(batch.length-n)+' excluded':'')+'. '+
            (writable()?'Save applies changes across all review pages.':'Read-only mode. Export to download a copy.');
        $('export').hidden=!n;
        $('export').textContent=n>1?'Export ZIP':'Export NFO';
        $('save').hidden=!saveCount||!writable();
        $('save').textContent='Save '+fmt(saveCount)+' '+plural(saveCount);
        showSummary(0);
    }catch(e){
        if(edits===batch){$('hint').textContent='Review interrupted.';$('result').textContent=e.message;}
    }
}
function lock(value){
    writing=value;
    $('confirm').inert=value;
}
$('export').onclick=async()=>{
    lock(true);
    try{
        const blob=await api('export',{Edits:edits});
        const link=node('a');
        link.href=URL.createObjectURL(blob);
        link.download=edits.length>1?'haus-nfo.zip':reviewFiles.get(edits[0].ID).Target;
        link.click();
        setTimeout(()=>URL.revokeObjectURL(link.href),30000);
    }catch(e){$('result').textContent=e.message;}finally{lock(false);}
};
$('save').onclick=async()=>{
    if(writing||!writable())return;
    const batch=edits.filter(changed);
    lock(true);
    results=[];
    $('summary').replaceChildren();
    $('summaryPages').hidden=true;
    $('hint').textContent='Keep this window open until saving finishes.';
    $('confirmTitle').textContent='Saving changes';
    try{
        for(let i=0;i<batch.length;i+=pageSize){
            $('result').textContent='Saving… '+fmt(i)+' of '+fmt(batch.length);
            results.push(...await api('save',{Edits:batch.slice(i,i+pageSize)}));
        }
        $('result').textContent='';
    }catch(e){
        $('result').textContent=e.message+' Saving stopped. Scan again to check unconfirmed files.';
    }finally{
        lock(false);
        showingResults=true;
        $('confirmTitle').textContent='Save results';
        $('hint').textContent=fmt(results.filter(r=>!r.Error).length)+' of '+fmt(batch.length)+' saved.'+
            (results.length<batch.length?' '+fmt(batch.length-results.length)+' unconfirmed.':'');
        $('save').hidden=$('export').hidden=true;
        $('back').textContent='Done';
        $('editor').close();
        selected.clear();
        showSummary(0);
    }
};
$('confirm').oncancel=e=>{if(writing)e.preventDefault();};
for(const button of document.querySelectorAll('[data-close]'))button.onclick=()=>button.closest('dialog').close();
$('confirm').onclose=()=>{edits=[];results=[];reviewFiles=null;if($('back').textContent==='Done')load();};
document.addEventListener('visibilitychange',()=>{if(!document.hidden && !$('editor').open && !$('confirm').open && !selected.size)load();});
load();
