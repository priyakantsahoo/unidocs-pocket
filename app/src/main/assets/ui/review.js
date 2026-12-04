"use strict";

function smartInbox(){
  const pending=docs().filter(d=>!d.reviewed&&d.available);
  const groups=new Map();
  for(const d of pending){
    const key=d.directory||d.source;
    if(!groups.has(key))groups.set(key,[]);
    groups.get(key).push(d);
  }
  const suggestions=pending.filter(d=>d.suggestion).length;
  let html=back()+title('Smart Inbox',countLabel(pageData.total,'document')+' to review'+(suggestions?' · '+countLabel(suggestions,'suggested label')+' on this page':''))+
    button('exclusions','Ignored folders','','link');
  if(!pending.length)return html+'<p class="empty">You’re caught up. Newly discovered documents will appear here.</p>';
  for(const group of groups.values()){
    const first=group[0],source=first.directoryLabel||first.source;
    html+='<section><div class="section-head inbox-group"><h2>'+esc(source)+'</h2>'+
      (first.directory?button('ignoreAsk','Ignore folder',first.id,'link'):'')+'</div>'+
      group.map(d=>documentRow(d,'')+suggestionActions(d)).join('')+'</section>';
  }
  return html;
}
function suggestionActions(d){
  if(!d.suggestion)return '';
  const key=d.id+'|'+d.suggestion;
  return '<div class="suggestion"><strong>Suggested · '+esc(d.suggestion)+'</strong><p class="fine">'+esc(d.classificationReason)+'</p>'+
    '<div class="decision">'+button('confirmSuggestion','Accept',key+'|'+d.suggestion,'btn')+
    button('changeSuggestion','Change',key,'btn alt')+'</div></div>';
}
function confirmSuggestion(value){
  const [id,expected,label]=value.split('|');
  const saved=Pocket.resolveSuggestion(Number(id),expected,label);
  close();reloadModel();render();toast(saved?'Classification saved':'Suggestion changed. Review the current match.');
}
function changeSuggestion(value){
  const [id,expected]=value.split('|'),d=doc(id);
  if(!d||d.suggestion!==expected){reloadModel();render();return;}
  modal('Choose classification','<p class="fine">'+esc(d.name)+'</p><div class="stack">'+
    [...model.labels,'Unclassified'].map(label=>button('confirmSuggestion',label,value+'|'+(label==='Unclassified'?'':label),'btn alt')).join('')+'</div>');
}
function exclusions(){
  modal('Ignored folders',(model.excluded||[]).length?model.excluded.map(f=>
    '<div class="folder-line"><span class="file-info">'+esc(f.label)+'</span>'+button('restoreDirectory','Restore',f.key,'link')+'</div>').join(''):
    '<p class="fine">Choose Ignore folder in Smart Inbox or a document’s menu to exclude a source folder.</p>');
}
function markReviewed(ids){
  Pocket.reviewDocuments(JSON.stringify(ids));
  close();reloadModel();
  if(route.page==='Selection')actions.back();else render();
  toast(countLabel(ids.length,'document')+' marked reviewed');
}

function copyGroup(id){
  return JSON.parse(Pocket.copies(Number(id)))[0];
}
function linkedCopies(d){
  const group=copyGroup(d.id);
  if(!group)return '';
  const others=group.ids.filter(id=>id!==d.id).map(doc).filter(file=>file&&file.available);
  if(!others.length)return '';
  return '<section class="linked-copies"><h2>Identical copies</h2>'+others.map(file=>
    '<button class="linked-copy" '+act('detail',file.id)+'>'+copyLine(file)+icon('arrow')+'</button>').join('')+'</section>';
}
function copyLine(d){
  return '<div class="copy-line">'+badge(d)+'<span class="file-info"><strong>'+esc(d.name)+'</strong><span class="sub">'+
    esc(d.deleteLocation||d.source)+' · '+esc(d.size)+'</span></span></div>';
}
function chooseCopy(id){
  const group=copyGroup(id);
  if(!group){close();render();return;}
  const files=group.ids.map(doc).filter(d=>d&&d.available);
  if(files.length<2){close();render();return;}
  modal('Choose the copy to keep','<form id="keep-copy">'+files.map(d=>'<label class="check"><input type="radio" required name="keep" value="'+d.id+'">'+copyLine(d)+'</label>').join('')+
    '<button class="btn full">Review removal</button></form>');
  document.querySelector('#keep-copy').onsubmit=event=>{
    event.preventDefault();
    const keep=Number(event.currentTarget.elements.keep.value);
    const kept=files.find(d=>d.id===keep),others=files.filter(d=>d.id!==keep);
    if(!kept)return;
    modal('Remove duplicate copies?','<h3>Keep</h3>'+copyLine(kept)+'<h3>Permanently delete</h3>'+others.map(copyLine).join('')+
      '<div class="decision">'+button('close','Cancel','','btn alt')+'<button class="btn danger" id="remove-copies">Delete '+(others.length===1?'1 copy':others.length+' copies')+'</button></div>');
    document.querySelector('#remove-copies').onclick=()=>{
      deleting=true;
      sheetBody.innerHTML='<h2 id="sheet-title">Verifying and removing copies…</h2>';
      const selected=others.map(d=>({id:d.id,name:d.name,stamp:d.stamp,bytes:d.bytes}));
      Pocket.cleanDuplicates(keep,group.digest,JSON.stringify(selected));
    };
  };
}
window.duplicatesCleaned=(keep,report)=>{
  deleting=false;close();reloadModel();
  if(route.page==='Detail'&&!doc(route.id)&&doc(keep))route.id=keep;
  render();
  if(report.error)toast(report.error);
  else if(report.failures.length)modal('Cleanup result','<p>'+report.deleted+' removed</p>'+report.failures.map(f=>
    '<div class="copy-line"><span><strong>'+esc(f.name)+'</strong><span class="sub">'+esc(f.reason)+'</span></span></div>').join('')+button('close','Done','','btn full'));
  else toast(report.deleted===1?'1 copy removed':report.deleted+' copies removed');
  if(welcomeAfterDelete){welcomeAfterDelete=false;window.showPocketWelcome();}
};
Object.assign(actions,{
  confirmSuggestion,changeSuggestion,
  smartInbox:()=>go('Smart Inbox'),chooseCopy,exclusions,
  reviewOne:id=>markReviewed([Number(id)]),reviewSelected:()=>markReviewed([...route.chosen]),
  ignoreAsk:id=>{
    const d=readDocs([Number(id)])[0];if(!d||!d.directory)return;
    modal('Ignore this folder?','<p class="fine">'+esc(d.directoryLabel)+' and its subfolders will be hidden from Pocket. Your files stay on the device. Restore the folder from Ignored folders.</p><div class="decision">'+button('close','Cancel','','btn alt')+button('ignoreDirectory','Ignore folder',id)+'</div>');
  },
  ignoreDirectory:id=>{Pocket.ignoreDirectory(Number(id));close();reloadModel();render();toast('Folder ignored');},
  restoreDirectory:key=>{Pocket.restoreDirectory(key);reloadModel();render();exclusions();toast('Folder restored. Scanning for documents…');}
});
