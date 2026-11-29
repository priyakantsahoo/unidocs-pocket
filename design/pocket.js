"use strict";

const paths = {
  library: '<path d="M4 5v14m5-14v14m5-14v14m3-13 3 13"/>',
  folders: '<path d="M3 6a1 1 0 0 1 1-1h6l2 3h8a1 1 0 0 1 1 1v9a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1z"/>',
  search: '<circle cx="10.5" cy="10.5" r="6.5"/><path d="m16 16 4.5 4.5"/>',
  sources: '<rect x="6" y="2.5" width="12" height="19" rx="3"/><path d="M10 5h4m-3 13h2"/>',
  plus: '<path d="M12 5v14M5 12h14"/>', back:'<path d="m11 5-7 7 7 7M4 12h16"/>',
  arrow:'<path d="m10 6 6 6-6 6"/>', next:'<path d="M4 12h16m-6-6 6 6-6 6"/>',
  more:'<circle cx="12" cy="5" r="1"/><circle cx="12" cy="12" r="1"/><circle cx="12" cy="19" r="1"/>',
  close:'<path d="m6 6 12 12M6 18 18 6"/>',
  pdf:'<path d="M5 2h9l5 5v15H5zM14 2v6h5M8 17c5-7 2-10 2-7s2 7 6 6-5-3-8 2"/>',
  word:'<path d="M5 2h9l5 5v15H5zM14 2v6h5M8 12h8m-8 3h8m-8 3h5"/>',
  sheet:'<rect x="3" y="4" width="18" height="16" rx="2"/><path d="M3 9h18m-18 5h18M9 9v11"/>',
  slides:'<path d="M3 4h18M5 4v12h14V4M12 16v4m-5 1 5-2 5 2M8 12l3-3 2 1 3-3"/>',
  text:'<path d="M4 5h16M4 10h15M4 15h11M4 20h8"/>', code:'<path d="m8 7-5 5 5 5m8-10 5 5-5 5m-3-14-2 18"/>',
  share:'<circle cx="6" cy="12" r="3"/><circle cx="18" cy="5" r="3"/><circle cx="18" cy="19" r="3"/><path d="m9 10 6-4M9 14l6 4"/>',
  save:'<path d="M12 3v13m-5-5 5 5 5-5M4 17v4h16v-4"/>'
};
const icon = name => '<svg aria-hidden="true" viewBox="0 0 24 24">'+paths[name]+'</svg>';
const esc = value => String(value).replace(/[&<>"']/g, c => ({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
const formats = {
  PDF:['PDF','#f1ddd1','#913a23','pdf'], Word:['Word','#dce5ed','#315a7d','word'],
  Excel:['Excel','#e1e8d7','#426335','sheet'], PowerPoint:['PPT','#f0e5cd','#815b22','slides'],
  Text:['Text','#e9e5dc','#5c5749','text'], Markdown:['Markdown','#e7e0ef','#644d77','text'], HTML:['HTML','#d9e7e5','#366662','code']
};
const samples = [
  ['Studio proposal.pdf','PDF','1.8 MB','Documents','The studio proposal covers wayfinding, signage and the launch schedule.',[]],
  ['November budget.xlsx','Excel','84 KB','Documents','Travel expenses and the studio equipment budget for November.',['Studio']],
  ['Meeting notes.md','Markdown','6 KB','Pocket inbox','Decisions from the wayfinding workshop and next steps.',[]],
  ['Project brief.docx','Word','342 KB','Documents','The brief describes the studio identity and signage deliverables.',['Studio']],
  ['Rail tickets.pdf','PDF','238 KB','Pocket inbox','Return travel booking and carriage information.',['Travel']],
  ['Launch review.pptx','PowerPoint','2.4 MB','Documents','Launch milestones, feedback and ownership.',[]],
  ['Reading list.txt','Text','3 KB','Documents','Recommended books on typography and editorial design.',['Reference']],
  ['Handbook.html','HTML','64 KB','Documents','Team handbook with travel and expense guidelines.',['Reference']],
  ['Hotel receipt.pdf','PDF','162 KB','Pocket inbox','Payment received for two nights of accommodation.',[]],
  ['Assets register.xls','Excel','52 KB','Documents',null,['Studio']],
  ['Supplier terms.doc','Word','76 KB','Documents',null,['Reference']],
  ['Archive slides.ppt','PowerPoint','360 KB','Documents',null,['Reference']]
];
const seed = () => ({folders:['Studio','Travel','Reference'],connected:true,docs:samples.map(([name,type,size,source,body,folders],i)=>({id:i+1,name,type,size,source,body,folders,added:Date.now()-i*86400000}))});
const key='unidocs-pocket-ux-v1';
let model=seed();
try { const saved=JSON.parse(localStorage.getItem(key)); if(saved && Array.isArray(saved.docs) && Array.isArray(saved.folders)) model=saved; } catch {}
const persist=()=>{try{localStorage.setItem(key,JSON.stringify(model));}catch{toast('Changes are available for this session.');}};
const screen=document.querySelector('#screen'), nav=document.querySelector('nav'), sheet=document.querySelector('#sheet'), sheetBody=document.querySelector('#sheet-body');
let route={page:model.started?'Library':'Welcome'}, trail=[], timer;
const docs=()=>model.docs.filter(d=>d.source!=='Documents'||model.connected);
const doc=id=>model.docs.find(d=>d.id===Number(id));
const countLabel=(n,singular)=>n+' '+singular+(n===1?'':'s');
const tone=t=>'style="--tone:'+formats[t][1]+';--fg:'+formats[t][2]+'"';
const act=(action,value='')=>'data-action="'+action+'" data-value="'+esc(value)+'"';
const iconButton=(action,name,label,value='',cls='round')=>'<button class="'+cls+'" '+act(action,value)+' aria-label="'+esc(label)+'">'+icon(name)+'</button>';
const button=(action,label,value='',cls='btn')=>'<button class="'+cls+'" '+act(action,value)+'>'+esc(label)+'</button>';
const option=(action,name,label,desc,value='')=>'<button class="option" '+act(action,value)+'>'+icon(name)+'<span><strong>'+esc(label)+'</strong><span class="sub">'+esc(desc)+'</span></span></button>';
const title=(label,sub='',extra='')=>'<div class="heading"><div><h1>'+esc(label)+'</h1>'+(sub?'<p class="subtitle">'+esc(sub)+'</p>':'')+'</div>'+extra+'</div>';
const subhead=(label,action='',value='',link='')=>'<div class="section-head"><h2>'+esc(label)+'</h2>'+(action?button(action,link,value,'link'):'')+'</div>';
const back=()=>iconButton('back','back','Go back','','back');
const badge=d=>'<span class="file-icon" '+tone(d.type)+'>'+formatIcon(d.type)+'</span>';
function fileDate(d){
  const day=new Date(d.added||Date.now()-(d.id-1)*86400000);
  return day.toLocaleDateString(undefined,{day:'2-digit',month:'short',year:'numeric'});
}
function rows(items,query=''){
  if(!items.length)return '<p class="empty">'+(query?'No matching documents. Try another word or file type.':'No documents here yet.')+'</p>';
  return items.map(d=>{
    const inText=query && !d.name.toLowerCase().includes(query) && d.body?.toLowerCase().includes(query);
    return '<div class="row"><button class="row-main" '+act('detail',d.id)+'>'+badge(d)+'<span class="file-info"><span class="name">'+esc(d.name)+'</span><span class="sub">'+esc(fileDate(d))+' · '+esc(d.size)+'</span>'+(inText?'<span class="matched">'+esc(d.body)+'</span>':'')+'</span></button>'+iconButton('menu','more','Actions for '+d.name,d.id,'more')+'</div>';
  }).join('');
}
function tiles(){
  return '<div class="types" aria-label="Browse by file type">'+['All',...Object.keys(formats)].map(t=>
    '<button class="type" '+(t==='All'?act('all'):act('type',t))+'><span>'+formatIcon(t)+'</span><strong>'+esc(t==='All'?'All':formats[t][0])+'</strong></button>'
  ).join('')+'</div>';
}
function welcome(){
  return '<div class="welcome"><div class="welcome-copy"><div class="app-wordmark"><b class="pocket-mark" aria-hidden="true"></b>Unidocs Pocket</div><h1>Your documents,<br>in one place.</h1><p>Find, file and share your documents<br>right from your phone.</p></div><div class="welcome-art" role="img" aria-label="A reader holding a tablet surrounded by colorful document tiles"></div>'+button('start','Get started  →','','btn full')+'</div>';
}
function home(){
  return '<button class="searchbox" '+act('goSearch')+'>'+icon('search')+'Search your documents…</button>'+tiles()+
    '<button class="recent" '+act('recent')+'><span class="recent-icon">'+icon('word')+'</span><span><strong>Recently Added</strong><small>View your latest documents</small></span>'+icon('arrow')+'</button>'+
    subhead('All Documents','all','','See all')+rows(docs().slice(0,6));
}
function folders(){
  return '<p class="eyebrow">Your collections</p>'+title('Folders','Group documents across device locations.',iconButton('newFolder','plus','Create a folder','','add'))+
    '<button class="unfiled-row" '+act('unfiled')+'>'+icon('folders')+'<span>Unfiled documents</span><strong>'+docs().filter(d=>!d.folders.length).length+'</strong>'+icon('arrow')+'</button><div class="stack">'+model.folders.map(f=>'<button class="folder-line" '+act('folder',f)+'><span class="folder-icon">'+icon('folders')+'</span><span class="file-info"><strong>'+esc(f)+'</strong><span class="sub">'+countLabel(docs().filter(d=>d.folders.includes(f)).length,'document')+'</span></span>'+icon('arrow')+'</button>').join('')+'</div>';
}
function searchResults(){
  const q=(route.query||'').trim().toLowerCase(), type=route.type||'All';
  const matches=docs().filter(d=>(type==='All'||d.type===type)&&[d.name,d.body,...d.folders].some(s=>s?.toLowerCase().includes(q)));
  document.querySelector('#results').innerHTML=subhead(q||type!=='All'?countLabel(matches.length,'result'):'All documents')+rows(matches,q);
}
function render(){
  const p=route.page;
  document.querySelector('#phone').classList.toggle('first-run',p==='Welcome');
  const hour=new Date().getHours();
  const greeting=hour<12?'Good morning':hour<18?'Good afternoon':'Good evening';
  document.querySelector('.identity').innerHTML=p==='Library'?'<span class="greeting">'+greeting+'</span><strong>Reader <span aria-hidden="true">👋</span></strong>':'<span class="app-wordmark"><b class="pocket-mark" aria-hidden="true"></b>Unidocs Pocket</span>';
  document.querySelector('#header-add').hidden=p!=='Library';
  const top=trail[0]?.page||p;
  nav.innerHTML=['Library','Folders','Search'].map(n=>'<button '+act('tab',n)+(top===n?' aria-current="page"':'')+'><span>'+icon(n.toLowerCase())+'</span>'+n+'</button>').join('');
  if(p==='Welcome')screen.innerHTML=welcome();
  else if(p==='Library')screen.innerHTML=home();
  else if(p==='Folders')screen.innerHTML=folders();
  else if(p==='Search'){
    screen.innerHTML='<p class="eyebrow">Local index</p>'+title('Search','Find filenames, folders and indexed text.')+'<label class="searchbox">'+icon('search')+'<input type="search" id="query" aria-label="Search documents" placeholder="Try “wayfinding”" value="'+esc(route.query||'')+'"></label><div class="chips">'+['All',...Object.keys(formats)].map(t=>button('filter',t,t,'chip '+((route.type||'All')===t?'on':''))).join('')+'</div><div id="results"></div>';
    document.querySelector('#query').oninput=e=>{route.query=e.target.value;searchResults();};searchResults();
  } else if(p==='Detail'){
    const d=doc(route.id);
    screen.innerHTML=back()+'<div class="detail-icon">'+badge(d)+'</div><p class="eyebrow">Document details</p><h1 class="detail-title">'+esc(d.name)+'</h1><div class="action-row">'+button('file','Organize',d.id)+button('share','Share a copy',d.id,'btn alt')+'</div><dl class="facts">'+[['Location',d.source],['Size',d.size],['Folders',d.folders.join(', ')||'Unfiled'],['Search coverage',d.body?'Filename and text':'Filename only']].map(([k,v])=>'<div><dt>'+k+'</dt><dd>'+esc(v)+'</dd></div>').join('')+'</dl>'+(d.body?subhead('Indexed text')+'<p class="excerpt">'+esc(d.body)+'</p>':'')+button('export','Save a copy to…',d.id,'link');
  } else if(p==='Types')screen.innerHTML=back()+title('File types','Automatically grouped by format.')+'<div class="stack">'+tiles(true)+'</div>';
  else {
    let list=docs(), label=p;
    if(p==='Recently Added')list=list.slice(0,5);
    if(p==='Folder'){label=route.value;list=list.filter(d=>d.folders.includes(label));}
    if(p==='Type'){label=route.value;list=list.filter(d=>d.type===label);}
    if(p==='Unfiled')list=list.filter(d=>!d.folders.length);
    screen.innerHTML=back()+title(label,countLabel(list.length,'document'),p==='Folder'?iconButton('manage','more','Manage folder',label):'')+
      (p==='Unfiled'?'<p class="fine">Use a document’s action menu to file it in a folder.</p>':'')+rows(list);
  }
}
function go(page,props={}){trail.push(route);route={page,...props};render();screen.scrollTop=0;screen.focus();}
function tab(page){trail=[];route={page};render();screen.scrollTop=0;screen.focus();}
function toast(msg){const n=document.querySelector('#notice');n.textContent=msg;n.className='show';clearTimeout(timer);timer=setTimeout(()=>n.className='',3000);}
function modal(title,html){sheetBody.innerHTML='<div class="sheet-head"><h2 id="sheet-title">'+esc(title)+'</h2>'+iconButton('close','close','Close')+'</div>'+html;if(!sheet.open)sheet.showModal();sheet.scrollTop=0;}
function close(){if(sheet.open)sheet.close();}
function organize(id){const d=doc(id);modal('Organize document','<p class="fine">'+esc(d.name)+' can belong to several folders.</p><div class="stack">'+model.folders.map(f=>'<label class="check"><input name="membership" type="checkbox" value="'+esc(f)+'" '+(d.folders.includes(f)?'checked':'')+'>'+esc(f)+'</label>').join('')+'</div>'+button('newDuring','Create a folder',id,'link')+button('saveMembership','Save folders',id,'btn full'));}
function nameForm(current='',id=''){modal(current?'Rename folder':'Create a folder','<form id="folder-form"><label>Folder name<input class="field" id="folder-name" maxlength="60" required value="'+esc(current)+'" autofocus></label><p class="fine" id="error" role="alert"></p><button class="btn full">Save folder</button></form>');document.querySelector('#folder-form').onsubmit=e=>{
  e.preventDefault();const input=document.querySelector('#folder-name'),f=input.value.trim();
  if(!f||model.folders.some(v=>v!==current&&v.toLowerCase()===f.toLowerCase())){document.querySelector('#error').textContent='Enter a unique folder name.';return;}
  if(current){model.folders=model.folders.map(v=>v===current?f:v);model.docs.forEach(d=>d.folders=d.folders.map(v=>v===current?f:v));route.value=f;}else model.folders.push(f);
  persist();render();if(id){organize(id);for(const box of sheet.querySelectorAll('[name=membership]'))box.checked=pendingFolders.includes(box.value)||box.value===f;}else close();toast('Folder saved');
};}
let pendingFolders=[];
function sources(){
  modal('Device sources','<p class="fine">Prototype with sample files. Try connecting or disconnecting the sample device folder.</p>'+option('sourceToggle','folders','Documents',model.connected?'Connected · tap to disconnect':'Disconnected · tap to connect')+'<p class="callout">On Android, choose a folder to grant access. For a restricted location such as the Downloads root, select individual files.</p>'+option('incoming','share','Share to Pocket','Preview receiving a sample attachment')+option('saveDestination','save','Save to Pocket from another app','Preview the Android save destination')+button('welcome','Show welcome screen','','link')+button('close','Done','','link'));
}
const incomingSample={name:'Workshop agenda.docx',type:'Word',size:'96 KB',body:'Agenda for the wayfinding workshop and supplier review.'};
const downloadedSample={name:'Travel itinerary.pdf',type:'PDF',size:'208 KB',body:'Train times, hotel reservation and travel contacts.'};
const pickedSample={name:'Materials guide.pdf',type:'PDF',size:'410 KB',body:'Paper samples and materials for the studio signage project.'};
function intake(mode){
  const received=mode==='receive',downloaded=mode==='destination';
  const s=downloaded?downloadedSample:received?incomingSample:pickedSample,existing=model.docs.find(d=>d.name===s.name && d.body===s.body);
  modal(received||downloaded?'Save to Pocket':'Import a document','<p class="eyebrow">Sample '+(downloaded?'Android save dialog · Pocket inbox':received?'share from another app':'Android file picker selection')+'</p><div class="row">'+badge(s)+'<div><strong>'+s.name+'</strong><p class="sub">'+s.size+'</p></div></div><p class="fine">'+(existing?'This sample is already in Pocket. Open the existing document to organize it.':'Keep a copy in the Pocket inbox. You can file it now or later.')+'</p>'+(existing?button('detail','Open existing document',existing.id,'btn full'):'<label>Folder<select class="field" id="destination"><option value="">Unfiled</option>'+model.folders.map(f=>'<option>'+esc(f)+'</option>').join('')+'</select></label>'+button('saveSample','Save to Pocket',mode,'btn full')));
}
const actions={
  start:()=>{model.started=true;persist();tab('Library');},welcome:()=>{close();tab('Welcome');},recent:()=>go('Recently Added'),
  close,tab,back:()=>{route=trail.pop()||{page:'Library'};render();screen.scrollTop=0;screen.focus();},goSearch:()=>{tab('Search');document.querySelector('#query').focus();},
  types:()=>go('Types'),type:t=>go('Type',{value:t}),all:()=>go('All documents'),unfiled:()=>go('Unfiled'),folder:f=>go('Folder',{value:f}),
  detail:id=>{close();go('Detail',{id});}, filter:t=>{route.type=t;render();},file:organize,newFolder:()=>nameForm(),
  newDuring:id=>{pendingFolders=[...sheet.querySelectorAll('[name=membership]:checked')].map(n=>n.value);nameForm('',id);},
  saveMembership:id=>{doc(id).folders=[...sheet.querySelectorAll('[name=membership]:checked')].map(n=>n.value);persist();close();render();toast('Folders updated');},
  manage:f=>modal(f,'<div class="stack">'+button('rename','Rename folder',f,'btn alt')+button('removeAsk','Remove folder',f,'btn alt')+'</div>'),
  rename:f=>nameForm(f),removeAsk:f=>modal('Remove '+f+'?','<p class="fine">Documents stay in your library. Those without another folder will appear in Unfiled.</p>'+button('removeFolder','Remove folder',f,'btn full')),
  removeFolder:f=>{model.folders=model.folders.filter(x=>x!==f);model.docs.forEach(d=>d.folders=d.folders.filter(x=>x!==f));persist();close();tab('Folders');toast('Folder removed');},
  menu:id=>modal(doc(id).name,'<div class="stack">'+option('detail','library','Document details','Location, folders and indexed text',id)+option('file','folders','Organize','Choose one or more folders',id)+option('share','share','Share a copy','Send to another app',id)+option('export','save','Save a copy to…','Choose a device location',id)+'</div>'),
  share:id=>modal('Share a copy','<p class="fine">'+esc(doc(id).name)+'</p><p class="callout">Android handoff preview. The system Sharesheet lets you choose an installed app such as email or WhatsApp and select a recipient there.</p>'+button('close','Done','','btn full')),
  export:id=>modal('Save a copy to…','<p class="fine">'+esc(doc(id).name)+'</p><p class="callout">Android handoff preview. Choose a destination in the system save dialog and confirm the filename.</p>'+button('close','Done','','btn full')),
  add:()=>modal('Add documents','<div class="stack">'+option('pick','word','Import files','Keep selected documents in the Pocket inbox')+option('sources','folders','Connect a folder','Index files in their original location')+'</div>'),
  sources,sourceToggle:()=>{model.connected=!model.connected;persist();tab('Library');sources();}, incoming:()=>intake('receive'),pick:()=>intake('pick'),saveDestination:()=>intake('destination'),
  saveSample:mode=>{const s=mode==='destination'?downloadedSample:mode==='receive'?incomingSample:pickedSample,f=document.querySelector('#destination').value;
    model.docs.unshift({...s,added:Date.now(),id:Math.max(0,...model.docs.map(d=>d.id))+1,source:'Pocket inbox',folders:f?[f]:[]});persist();close();tab('Library');toast('Saved to Pocket');}
};
document.querySelector('#header-add').innerHTML=icon('plus');
document.querySelector('#header-add').onclick=actions.add;
document.querySelector('#sources').innerHTML=icon('sources');
document.querySelector('#sources').onclick=sources;
document.addEventListener('click',e=>{const target=e.target.closest('[data-action]');if(target)actions[target.dataset.action]?.(target.dataset.value);});
sheet.addEventListener('click',e=>{if(e.target===sheet){const b=sheet.getBoundingClientRect();if(e.clientY<b.top||e.clientX<b.left||e.clientX>b.right||e.clientY>b.bottom)close();}});
render();
