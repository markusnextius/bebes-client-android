'use strict';
(function () {
  const api=window.Bebes;
  const native=Boolean(api && typeof api.act==='function' && typeof api.state==='function');
  const main=document.querySelector('#main'), header=document.querySelector('#header'), tabs=document.querySelector('#tabs');
  const coreTabs=['home','profiles','tools'];
  const defaults={lang:'ru',theme:'light',reconnect:true,guard:true,mode:'all',rules:[],ruDirect:false,directRules:[],domains:[],directApps:[],vpnApps:[],forceVpnApps:[]};
  let demo=!native, page='home', stack=[], kind='profile', draft='', ruleDraft=null, demoPending=null, network=true, wanted=false, timer=0, toastTimer=0;
  let history=[],lastSample=0,prevStamp='',state,liveStamp='';
  function storedSettings(){try{return JSON.parse(localStorage.getItem('bebes-demo-settings'))||{};}catch(_){return {};}}
  const demoState={phase:'idle',message:'',host:'',up:0,down:0,upRate:0,downRate:0,ping:-1,seconds:0,profiles:[{id:'studio',name:'',host:'studio.example'},{id:'house',name:'',host:'home.example'}],selected:'studio',subscriptionHost:'studio.example',updated:Date.now(),settings:{...defaults,...storedSettings()},events:[],pending:null,busy:false};
  function nativeState(){try{return JSON.parse(api.state());}catch(_){return {phase:'error',message:'Bebes Client',profiles:[],events:[],settings:{...defaults}};}}
  function read(){state=demo?demoState:nativeState();state.settings={...defaults,...state.settings};state.profiles=Array.isArray(state.profiles)?state.profiles:[];state.events=Array.isArray(state.events)?state.events:[];if(!Array.isArray(state.settings.rules))state.settings.rules=[];}
  function lang(){return ['ru','en','zh'].includes(state.settings.lang)?state.settings.lang:'ru';}
  function tr(k){const v=window.clientWords[k];return v?v[['ru','en','zh'].indexOf(lang())]:k;}
  function esc(v){return String(v==null?'':v).replace(/[&<>"']/g,s=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[s]));}
  function localName(p){if(!p)return '';if(demo&&!p.name&&p.id==='studio')return tr('studio');if(demo&&!p.name&&p.id==='house')return tr('homeProfile');return p.name||p.host||'';}
  function tag(x){return '<span class="tag">'+esc(x)+'</span>';}
  const shapes={
    home:'<path d="m9 15 6-6m-5 7-2 2a4 4 0 0 1-6-6l4-4a4 4 0 0 1 6 0m0 8a4 4 0 0 0 6 0l4-4a4 4 0 0 0-6-6l-2 2"/>',
    profiles:'<path d="m2 7 10-5 10 5-10 5-10-5Zm0 5 10 5 10-5M2 17l10 5 10-5"/>',
    more:'<circle cx="5" cy="12" r="1"/><circle cx="12" cy="12" r="1"/><circle cx="19" cy="12" r="1"/>',
    book:'<path d="M12 6C9 4 5 4 2 5v14c3-1 7-1 10 1 3-2 7-2 10-1V5c-3-1-7-1-10 1v14"/>',
    tools:'<path d="M3 19V9m6 10V5m6 14v-7m6 7V3M1 19h22"/>',
    log:'<path d="M4 4v16m5-15h12M9 12h9m-9 7h12"/>',
    settings:'<path d="m10 2 4 0 .6 2.6 2 .9 2.4-.9 2 3.5-1.8 1.7.2 2.3 1.7 1.8-2 3.5-2.5-.7-1.9 1.1-.7 2.7h-4l-.7-2.7-1.9-1.1-2.4.7-2-3.5 1.8-1.9v-2.1L3 8.1l2-3.5 2.6.9 1.8-.9Z"/><circle cx="12" cy="11.7" r="3"/>',
    route:'<path d="M5 21V4m-3 4 3-4 4 4M5 17h6l8-10m-7 0h7v7"/>',
    globe:'<circle cx="12" cy="12" r="9"/><path d="M3 12h18m-9-9c-5 5-5 13 0 18 5-5 5-13 0-18Z"/>',
    back:'<path d="m15 4-8 8 8 8"/>',next:'<path d="m9 5 7 7-7 7"/>',add:'<path d="M12 4v16M4 12h16"/>',
    scan:'<path d="M3 9V3h6m6 0h6v6m0 6v6h-6m-6 0H3v-6m3-3h12"/>',
    photo:'<rect x="3" y="3" rx="2" width="18" height="18"/><path d="m3 17 6-6 4 4 3-3 5 5"/><circle cx="16" cy="8" r="1"/>',
    server:'<rect x="4" y="3" width="16" height="8" rx="2"/><rect x="4" y="14" width="16" height="7" rx="2"/><path d="M8 7h1m-1 10h1"/>',
    tick:'<path d="m4 12 5 5L20 6"/>',down:'<path d="M12 3v17m-6-6 6 6 6-6"/>',up:'<path d="M12 21V4m-6 6 6-6 6 6"/>',demo:'<path d="m7 4 13 8-13 8Z"/>',
    lock:'<rect x="4" y="10" width="16" height="11" rx="2"/><path d="M8 10V7a4 4 0 0 1 8 0v3"/>',sync:'<path d="M20 8a8 8 0 0 0-14-2L3 9m0-6v6h6m-5 7a8 8 0 0 0 14 2l3-3m0 6v-6h-6"/>',clock:'<circle cx="12" cy="12" r="9"/><path d="M12 6v6l4 3"/>'
  };
  function icon(name,size=19){return '<svg aria-hidden="true" width="'+size+'" height="'+size+'" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.65" stroke-linecap="round" stroke-linejoin="round">'+(shapes[name]||shapes.server)+'</svg>';}
  function button(label,act,cls='outline',off=false){return '<button class="'+cls+'" type="button" data-a="'+esc(act)+'"'+(off?' disabled':'')+'>'+esc(label)+'</button>';}
  function row(label,note,ic,action,end,cls=''){return '<button class="row '+cls+'" type="button" data-a="'+esc(action)+'"><span class="square">'+icon(ic)+'</span><span class="words"><strong>'+esc(label)+'</strong>'+(note?'<small>'+esc(note)+'</small>':'')+'</span><span class="row-end">'+(end==null?icon('next',14):end)+'</span></button>';}
  function go(to){if(to!==page){stack.push(page);page=to;}render(true);}
  function tab(to){openProfile='';editProfile=null;stack=[];page=to;render(true);}
  window.backBebes=function(){if(!demo&&state.settings.chooseLanguage)return false;if(page==='review'){dismissed=JSON.stringify(state.pending);if(!demo)dispatch('cancel');else demoState.pending=demoPending=null;pendingJump=false;awaitingConfirm=false;}if(page==='editProfile'||page==='deleteProfile')editProfile=null;if(stack.length){page=stack.pop();render(true);return true;}if(page!=='home'){tab('home');return true;}return false;};
  function toast(text){let box=document.querySelector('#toast');box.textContent=text;box.classList.add('show');clearTimeout(toastTimer);toastTimer=setTimeout(()=>box.classList.remove('show'),3600);}
  function selected(){return state.profiles.find(p=>p.id===state.selected)||null;}
  function bytes(n){const m=Math.max(0,Number(n)||0);const units=lang()==='ru'?['Б','КБ','МБ','ГБ']:['B','KB','MB','GB'];const level=Math.min(3,Math.floor(Math.log(m||1)/Math.log(1000)));return (m/Math.pow(1000,level)).toLocaleString(lang(),{maximumFractionDigits:level?1:0})+' '+units[level];}
  function elapsed(n){const s=Math.max(0,Math.floor(Number(n)||0));return [Math.floor(s/3600),Math.floor(s/60)%60,s%60].map(n=>String(n).padStart(2,'0')).join(':');}
  function currentTab(){if(page==='log'||page==='lab')return 'tools';if(coreTabs.includes(page))return page;if(['import','review','demoQR'].includes(page))return 'profiles';return stack.find(p=>coreTabs.includes(p))||'home';}
  function subtitleMode(s){
    if(s.mode==='selected')return tr('vpnIPs')+' · '+s.rules.length;
    if(s.mode==='apps')return tr('vpnAppsOnly')+' · '+s.vpnApps.length;
    return tr(s.ruDirect||s.directRules.length||s.domains.length||s.directApps.length?'exceptionsOn':'vpnDefault');
  }
  function headerUI(){const sub=!coreTabs.includes(page);header.innerHTML='<div><img class="brand brand-day" src="brand.png" alt="bebes"><img class="brand brand-night" src="brand-night.png" alt="bebes"></div><div class="hdr-actions">'+(demo?'<button class="demo-badge" data-a="scenario">'+esc(tr('demo'))+'</button>':'')+(sub?'<button class="back" data-a="back">'+icon('back',22)+esc(tr('back'))+'</button>':'<button class="icon-btn" data-a="settings" aria-label="'+esc(tr('settings'))+'">'+icon('settings',23)+'</button>')+'</div>';tabs.innerHTML=coreTabs.map(p=>'<button class="'+(currentTab()===p?'sel':'')+'" data-a="tab:'+p+'"'+(currentTab()===p?' aria-current="page"':'')+'>'+icon(p,20)+esc(tr(p))+'</button>').join('');}
  function H(k){return '<h1>'+esc(tr(k))+'</h1>';}
  function legend(k){return '<p class="eyebrow">'+esc(tr(k))+'</p>';}
  function active(){return ['connecting','online','retry','blocked'].includes(state.phase);}
  function home(){
    const isOn=state.phase==='online',hasSession=isOn||['retry','blocked'].includes(state.phase);const p=selected();
    const checkButton=p&&!p.external&&!demo&&!active()?'<div class="tight">'+button(tr('gatewayCheck'),'gateway-check','outline',state.busy)+
      (String(p.host).includes('/bebes-pilot/pq?')?button(tr('resetPeer'),'peer-forget','outline',state.busy):'')+'</div>':'';
    const line=p?localName(p)+(p.name&&p.host&&p.name!==p.host?' · '+p.host:''):tr('noProfile');
    return '<div class="connection-title">'+H('title')+'<button type="button" class="journal-link guide-link" data-a="guide">'+icon('book',16)+esc(tr('guide'))+'</button></div>'+'<div class="profile-line"><i class="dot '+(isOn?'on':'')+'"></i>'+esc(line)+'</div><div class="status '+(isOn?'on':'')+'">'+esc(tr(state.phase||'idle'))+'</div><div class="wire '+(isOn?'on':'')+'" aria-hidden="true"><i></i><b></b><em></em><b></b><i></i></div>'+button(tr(active()?'disconnect':(p?'connect':'addProfile')),active()?'stop':(p?'connect':'import'),'primary',!active()&&state.busy)+checkButton+(!p&&!demo?'<div class="tight">'+button(tr('welcomeDemo'),'enterDemo')+'</div>':'')+(state.message&&!isOn&&state.phase!=='idle'?'<p class="inline-msg">'+esc(state.message)+'</p>':'')+'<div class="metric-grid"><div><small>'+esc(tr('ping'))+'</small><b>'+(isOn&&state.ping>=0?esc(state.ping)+' '+esc(tr('ms')):'—')+'</b></div><div><small>'+esc(tr('time'))+'</small><b>'+(hasSession?elapsed(state.seconds):'—')+'</b></div></div><section class="card"><h2>'+esc(tr('traffic'))+'</h2><div class="rates">'+['down','up'].map((dir,i)=>'<div><span class="rate-name '+dir+'">'+icon(dir,14)+esc(tr(i?'upload':'download'))+'</span><b>'+(hasSession?esc(bytes(state[dir+'Rate']))+(lang()==='ru'?'/с':'/s'):'—')+'</b><small>'+(hasSession?esc(bytes(state[dir])+' '+tr('ses')):'—')+'</small></div>').join('')+'</div>'+chart()+'<span class="chart-note">'+esc(tr('graph'))+'</span></section><div class="group">'+row(tr('route'),subtitleMode(state.settings),'route','routes')+'</div>'+(demo?'<div class="tight">'+button(tr('scene'),'scenario')+'</div>':'');
  }
  function chart(){const s=history.slice(-30),max=Math.max(1,...s.map(a=>Math.max(a[0],a[1]))), series=i=>s.map((a,j)=>Math.round((30-s.length+j)*10)+','+Math.round(36-33*a[i]/max)).join(' ');return '<svg class="chart" viewBox="0 0 290 39" preserveAspectRatio="none" aria-hidden="true"><path d="M0 3h290M0 20h290M0 37h290" stroke="var(--line)" stroke-width=".6" fill="none"/>'+(!s.length?'':'<polygon points="'+((30-s.length)*10)+',37 '+series(0)+' 290,37" fill="var(--green-soft)"/><polyline points="'+series(0)+'" stroke="var(--green)" fill="none" stroke-width="1.6"/><polyline points="'+series(1)+'" stroke="var(--violet)" fill="none" stroke-width="1.4"/>')+'</svg>';}
  let openProfile='', editProfile=null, gesture=null, ignoreClickUntil=0;
  function profileRows(p) {
    return p.map(v=>{
      const id=esc(v.id), opened=openProfile===v.id;
      return '<div class="profile-swipe'+(opened?' opened':'')+'" data-profile="'+id+'">'+
        '<div class="swipe-actions"'+(opened?'':' inert aria-hidden="true"')+'>'+
        button(tr('editProfile'),'edit:'+id,'edit-action')+button(tr('remove'),'delete:'+id,'delete-action')+'</div>'+
        '<div class="profile-face">'+row(localName(v),v.host||'','server','profile:'+id,v.id===state.selected?tag(tr('selected')):'',v.id===state.selected?'sel':'')+
        '<button class="profile-more" data-a="more:'+id+'" aria-expanded="'+opened+'" aria-label="'+esc(tr('actionsFor')+' '+localName(v))+'">'+icon('more',20)+'</button></div></div>';
    }).join('');
  }
  function revealProfile(id) {
    openProfile=id;
    for(const item of main.querySelectorAll('.profile-swipe')){
      const opened=item.dataset.profile===id, actions=item.querySelector('.swipe-actions');
      item.classList.toggle('opened',opened);
      item.style.removeProperty('--drag');
      actions.toggleAttribute('inert',!opened);
      actions.setAttribute('aria-hidden',String(!opened));
      for(const b of actions.querySelectorAll('button')) b.tabIndex=opened?0:-1;
      item.querySelector('.profile-more').setAttribute('aria-expanded',String(opened));
    }
  }
  main.addEventListener('pointerdown',e=>{
    const face=e.target.closest('.profile-face');
    if(!face || !e.isPrimary || e.button!==0)return;
    const item=face.parentElement;
    gesture={item, face, pointer:e.pointerId, x:e.clientX, y:e.clientY, dragging:false,
      startedOpen:openProfile===item.dataset.profile, width:item.querySelector('.swipe-actions').offsetWidth};
  });
  main.addEventListener('pointermove',e=>{
    if(!gesture || gesture.pointer!==e.pointerId)return;
    const g=gesture, dx=e.clientX-g.x, dy=e.clientY-g.y;
    if(!g.dragging){
      if(Math.abs(dy)>9 && Math.abs(dy)>Math.abs(dx)){gesture=null;return;}
      if(Math.abs(dx)<9 || Math.abs(dx)<Math.abs(dy)*1.3)return;
      g.dragging=true; revealProfile(g.startedOpen?g.item.dataset.profile:'');
      g.face.setPointerCapture(e.pointerId);
      g.item.classList.add('dragging');
    }
    const offset=Math.min(0,Math.max(-g.width,dx-(g.startedOpen?g.width:0)));
    g.item.style.setProperty('--drag',offset+'px');
  });
  function finishSwipe(e) {
    if(!gesture || e.pointerId!==gesture.pointer)return;
    const g=gesture; gesture=null;
    if(!g.dragging)return;
    const dx=e.clientX-g.x;
    const opened=e.type==='pointercancel'?g.startedOpen:(g.startedOpen?dx<40:dx< -36);
    g.item.classList.remove('dragging');
    revealProfile(opened?g.item.dataset.profile:'');
    ignoreClickUntil=Date.now()+250;
  }
  main.addEventListener('pointerup',finishSwipe);
  main.addEventListener('pointercancel',finishSwipe);
  document.addEventListener('click',e=>{
    if(Date.now()<ignoreClickUntil){e.preventDefault();e.stopImmediatePropagation();}
  },true);

  function profileForm(){
    if(!editProfile)return H('profiles');
    const p=editProfile;
    if(page==='deleteProfile')return H('deleteTitle')+'<div class="card profile-confirm"><h2>'+esc(p.name)+'</h2><p class="small">'+esc(p.host)+'</p></div><div class="actions">'+button(tr('remove'),'commitDelete','confirm-delete',state.busy)+button(tr('cancel'),'back')+'</div>';
    return H('editProfile')+'<form class="profile-form"><label>'+esc(tr('profileName'))+
      '<input id="edit-name" maxlength="64" class="field" autocomplete="off" value="'+esc(p.name)+'"></label><label>'+
      esc(tr('profileAddress'))+'<textarea id="edit-address" class="field" rows="2" spellcheck="false" autocapitalize="none" autocomplete="off">'+esc(p.address)+'</textarea></label>'+
      '<p class="small">'+esc(tr(p.external?'externalHint':'editAddressHint'))+'</p><div class="actions">'+button(tr('save'),'commitEdit','primary',state.busy)+button(tr('cancel'),'back')+'</div></form>';
  }
  window.bebesProfileChanged=id=>{
    if(!editProfile || editProfile.id!==id || !['editProfile','deleteProfile'].includes(page))return;
    editProfile=null; openProfile=''; tab('profiles');
  };
  main.addEventListener('input',e=>{
    if(!editProfile)return;
    if(e.target.id==='edit-name')editProfile.name=e.target.value;
    if(e.target.id==='edit-address')editProfile.address=e.target.value;
  });
  main.addEventListener('submit',e=>{
    if(e.target.matches('.profile-form')){e.preventDefault();handle('commitEdit');}
  });
  function profileAction(act,id){
    if(act==='more'){revealProfile(openProfile===id?'':id);return;}
    if(act==='edit'||act==='delete'){
      const p=state.profiles.find(item=>item.id===id);
      if(!p)return;
      if(active()&&p.id===state.selected){toast(tr('disconnectProfile'));return;}
      editProfile={id:p.id,name:localName(p),host:p.host,address:p.host,external:p.external};
      openProfile='';go(act==='edit'?'editProfile':'deleteProfile');return;
    }
    const p=editProfile;
    if(!p||state.busy)return;
    if(active()&&p.id===state.selected){toast(tr('disconnectProfile'));return;}
    if(act==='commitEdit'&&!p.address.trim()){toast(tr('invalidLink'));return;}
    if(!demo){dispatch(act==='commitEdit'?'profile-edit':'profile-delete',{id:p.id,name:p.name,address:p.address});return;}
    if(act==='commitEdit'){
      const old=state.profiles.find(item=>item.id===p.id);
      if(old){old.name=p.name.trim()||p.address.trim();old.host=p.address.trim();}
    }else{
      demoState.profiles=state.profiles.filter(item=>item.id!==p.id);
      if(demoState.selected===p.id)demoState.selected=demoState.profiles.length?demoState.profiles[0].id:'';
    }
    window.bebesProfileChanged(p.id);
  }

  function profiles(){const p=state.profiles;let content=H('profiles');
    if(state.subscriptionHost){content+=legend('subs')+'<section class="card"><div class="section-head"><h2>'+esc(state.subscriptionHost)+'</h2>'+button(tr(state.busy?'busy':'refresh'),'refresh','text-btn',state.busy)+'</div><div class="small">'+(state.updated?esc(tr('updated')+' '+new Date(Number(state.updated)).toLocaleString(lang())):'—')+'</div></section>';}
    content+=legend('profiles');
    content+=profileRows(p);
    if(!p.length)content+='<div class="card empty"><h2>'+esc(tr('noProfile'))+'</h2><p class="muted">'+esc(tr('intro'))+'</p></div>';
    return content+'<div class="actions">'+button('+ '+tr('add'),'import','primary')+(!p.length?button(tr('guideTitle'),'guide','text-btn'):'')+'</div>'+(state.message?'<p class="inline-msg">'+esc(state.message)+'</p>':'')+(state.subscriptionHost?'<p class="small">'+esc(tr('tipSub'))+'</p>':'');
  }
  function importer(){return H('import')+'<div class="pillset">'+['profile','sub'].map(k=>button(tr(k),'kind:'+k,k===kind?'sel':'')).join('')+'</div><div class="form"><label for="url" class="eyebrow">'+esc(tr(kind==='sub'?'subLink':'profileLink'))+'</label><div class="entry-box tight"><textarea class="field" id="url" autocapitalize="none" autocomplete="off" autocorrect="off" spellcheck="false" placeholder="'+(kind==='sub'?'https://…':tr('linkHint'))+'">'+esc(draft)+'</textarea>'+protocolList()+'</div><div class="actions">'+button(tr(draft.trim()?'next':demo?'sample':'paste'),draft.trim()?'parse':demo?'sample':'paste','primary',state.busy)+'</div></div><h2>'+esc(tr('qr'))+'</h2>'+row(tr('camera'),tr('cameraNote'),'scan','camera')+row(tr('photo'),tr('photoNote'),'photo','photo')+'<div class="actions">'+button(tr('file'),'file')+'</div>'+(state.message?'<p class="inline-msg">'+esc(state.message)+'</p>':'')+(demo?'<p class="small">'+esc(tr('demoImport'))+'</p>':'');}
  function review(){const p=state.pending||demoPending;if(!p)return H('import');return H(p.kind==='sub'?'checkSub':'checkProfile')+legend(p.kind==='sub'?'source':'server')+'<section class="card"><h2>'+esc(p.host||'')+'</h2><div class="small tight">'+esc(p.kind==='sub'?'HTTPS':p.protocol||'Bebes/1')+'</div></section>'+legend('subscriptionProfiles').replace(esc(tr('subscriptionProfiles')),esc(p.kind==='sub'?tr('subscriptionProfiles'):tr('profile')))+'<div class="card">'+(p.names||[]).map(v=>'<div class="logline"><i></i>'+esc(v)+'</div>').join('')+'<div class="small tight">'+esc(tr('count'))+' '+esc(p.count||0)+(p.skipped?' · '+esc(tr('skipped'))+' '+esc(p.skipped):'')+'</div></div><div class="actions">'+(p.external?'<p class="small">'+esc(tr('externalWarning'))+'</p>':'')+(p.kind==='sub'&&state.subscriptionHost?'<p class="small">'+esc(tr('guideReplace'))+'</p>':'')+button(tr(state.busy?'busy':p.kind==='profile'&&!active()?'saveAndSelect':'save'),'confirm','primary',state.busy||!(p.count>0))+button(tr('cancel'),'cancel')+'</div>';}
  function journal(){return H('log')+(state.events.length?state.events.slice().map(v=>'<div class="logline"><i></i><span>'+esc(typeof v==='string'?v:'')+'</span></div>').join(''):'<p class="muted">'+esc(tr('journalEmpty'))+'</p>');}
  function lamp(on){return '<span class="switch '+(on?'yes':'')+'" aria-hidden="true"></span>';}
  function settings(){const s=state.settings;return H('settings')+legend('interface')+row(tr('lang'),'', 'globe','language','<span class="small">'+esc(({ru:'Русский',en:'English',zh:'简体中文'})[lang()])+'</span>'+icon('next',13))+legend('theme')+'<div class="two">'+['light','dark'].map(k=>'<button type="button" class="swatch '+(s.theme===k?'sel':'')+'" data-a="theme:'+k+'" aria-pressed="'+(s.theme===k)+'"><i class="sample '+k+'"></i><span>'+esc(tr(k))+(s.theme===k?'<i class="check">'+icon('tick',14)+'</i>':'')+'</span></button>').join('')+'</div>'+legend('network')+row(tr('route'),subtitleMode(s),'route','routes')+row(tr('reconnect'),tr('reconnectNote'),'sync','toggle:reconnect',lamp(s.reconnect))+row(tr('guard'),tr('guardNote'),'lock','toggle:guard',lamp(s.guard))+(!demo?row(tr('directPQ'),tr('directNote'),'sync','toggle:directPQ',lamp(s.directPQ)):'')+legend('about')+'<div class="card"><b>Bebes Client '+esc(state.version || '')+'</b><div class="small tight">'+esc(tr('protocol'))+' Bebes/1</div></div>'+row(tr(demo?'demoTitle':'openDemo'),tr('demoInfo'),'demo',demo?'scenario':'enterDemo');}
  const languages=[['en','English'],['ru','Русский'],['zh','简体中文']];
  function language(first=false){
    return (first?'<div class="welcome"><img src="mark.png" width="72" height="72" alt="Bebes Client"><h1>Choose your language</h1>':H('lang'))+
      languages.map(([code,label])=>'<button class="choice lang-choice '+(!first&&code===lang()?'sel':'')+
        '" lang="'+code+'" data-a="lang:'+code+'"><span class="lang-code">'+code.toUpperCase()+'</span><b>'+label+'</b>'+
        icon(!first&&code===lang()?'tick':'next',17)+'</button>').join('')+(first?'</div>':'');
  }
  function protocolList(){
    const choices=['Bebes/1','VLESS','VMess','Trojan','Hysteria 2','Shadowsocks','SOCKS5','WireGuard'];
    return '<details class="supported"><summary>'+esc(tr('protocols'))+icon('next',16)+'</summary>'+
      '<div>'+choices.map((name,i)=>'<span>'+name+(i?'':' · '+esc(tr('preferred')))+'</span>').join('')+'</div>'+
      '<p class="small">'+esc(tr('formatNote'))+'</p></details>';
  }

  const listKeys=['rules','domains','directRules','directApps','vpnApps','forceVpnApps'];
  let installed=[],searchApps='',openedSection='',entryDrafts={};
  function startRoutes(){
    const settings=state.settings;
    ruleDraft={mode:settings.mode,ruDirect:settings.ruDirect};
    listKeys.forEach(k=>ruleDraft[k]=(settings[k]||[]).slice());
    openedSection='';entryDrafts={};
    go('routes');
  }
  function ruleEditor(key,title,disabled){
    const rules=ruleDraft[key],isDomain=key==='domains';
    return '<details data-section="'+key+'" class="card route-edit" '+(openedSection===key?'open':'')+'><summary>'+esc(tr(title))+
      (rules.length?' · '+rules.length:'')+'</summary>'+(isDomain?'<p class="route-help">'+esc(tr('sitesHelp'))+'</p>':'')+
      rules.map((value,i)=>'<div class="ruleline"><code>'+esc(value)+'</code>'+button(tr('remove'),'deleteEntry:'+key+':'+i,'text-btn',disabled)+'</div>').join('')+
      '<div class="split"><input class="field" data-rule="'+key+'" aria-label="'+esc(tr(title))+'" autocapitalize="none" autocomplete="off" spellcheck="false" '+
      (disabled?'disabled ':'')+'value="'+esc(entryDrafts[key]||'')+'" placeholder="'+(isDomain?'example.ru':'10.24.0.0/16')+'">'+
      '<button class="outline" aria-label="'+esc(tr('add'))+'" data-a="addEntry:'+key+'" '+(disabled?'disabled':'')+'>+</button></div></details>';
  }
  function routes(){
    const v=ruleDraft,disabled=!demo&&active();
    const modes=[['all','vpnDefault','vpnDefaultNote'],['apps','vpnAppsOnly','vpnAppsNote'],['selected','vpnIPs','vpnIPsNote']];
    let html=H('route')+modes.map(([k,title,note])=>row(tr(title),tr(note),'route','mode:'+k,v.mode===k?icon('tick',20):'',v.mode===k?'sel':'')).join('');
    if(v.mode==='all'){
      html+=legend('manual')+'<div class="card"><label class="route-check"><input type="checkbox" id="ru-direct" '+
        (v.ruDirect?'checked ':'')+(disabled?'disabled ':'')+'><span><strong>'+esc(tr('ruDirect'))+'</strong><small>'+esc(tr('ruHelp'))+'</small></span></label></div>';
      html+=row(tr('appsDirect'),tr('pickApps'),'profiles','pickApps')+ruleEditor('domains','sitesDirect',disabled)+ruleEditor('directRules','ipDirect',disabled);
    }else if(v.mode==='apps'){
      html+=row(tr('appsVia'),tr('pickApps')+' · '+v.vpnApps.length,'profiles','pickApps');
    }else html+=ruleEditor('rules','ipVia',disabled);
    return html+'<div class="actions">'+button(tr('apply'),'apply','primary',disabled)+'</div>'+(disabled?'<p class="small">'+esc(tr('readonlyRoute'))+'</p>':'');
  }
  function checkedApp(pkg,preset){
    const v=ruleDraft;
    return v.mode==='apps'?v.vpnApps.includes(pkg):v.directApps.includes(pkg)||(v.ruDirect&&preset&&!v.forceVpnApps.includes(pkg));
  }
  function appRows(){
    const q=searchApps.trim().toLocaleLowerCase();
    return installed.map(([pkg,label,preset],i)=>{
      if(!(label+' '+pkg).toLocaleLowerCase().includes(q))return '';
      return '<label class="route-check"><input type="checkbox" data-app="'+i+'" '+(checkedApp(pkg,preset)?'checked ':'')+
        (!demo&&active()?'disabled ':'')+'><span>'+esc(label)+'<small>'+esc(preset&&ruleDraft.ruDirect&&ruleDraft.mode==='all'?tr('preset')+' · '+pkg:pkg)+'</small></span></label>';
    }).join('')||'<p class="muted">'+esc(tr('noApps'))+'</p>';
  }
  function appPicker(){
    return H(ruleDraft.mode==='apps'?'appsVia':'appsDirect')+'<p class="route-help">'+esc(tr(ruleDraft.mode==='apps'?'appInHelp':'appExHelp'))+'</p>'+
      '<input type="search" class="field route-search" id="app-search" aria-label="'+esc(tr('findApp'))+'" placeholder="'+esc(tr('findApp'))+
      '" value="'+esc(searchApps)+'"><section class="app-list" id="app-list">'+appRows()+'</section><div class="actions">'+button(tr('done'),'back','primary')+'</div>';
  }
  function editList(key,value,on){
    const list=ruleDraft[key],i=list.indexOf(value);
    if(on&&i<0){if(list.length>=256){toast(tr('tooMany'));return false;}list.push(value);}
    if(!on&&i>=0)list.splice(i,1);
    return true;
  }
  function setApp(index,on){
    const [pkg,,preset]=installed[index];
    if(ruleDraft.mode==='apps')return editList('vpnApps',pkg,on);
    if(ruleDraft.ruDirect&&preset){
      if(!editList('forceVpnApps',pkg,!on))return false;
      return editList('directApps',pkg,false);
    }
    return editList('directApps',pkg,on);
  }
  function addEntry(key,field){
    let value=field.value.trim();
    if(key==='domains'){
      try{
        value=new URL('https://'+value.replace(/\.$/,'')).hostname;
        if(!/^(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z][a-z0-9-]+$/i.test(value)||/[\s/@:?#\\]/.test(field.value.trim())||value.length>253)throw Error();
      }catch(_){toast(tr('domainError'));field.focus();return false;}
    }else if(!validRule(value)||(key==='directRules'&&value.endsWith('/0'))){toast(tr('invalidRule'));field.focus();return false;}
    return editList(key,value,true);
  }
  window.bebesRoutesFailed=function(){toast(tr('unsavedRoute'));};
  window.bebesRoutesSaved=function(){
    if(page==='routes'){window.backBebes();toast(tr('savedRoutes'));}
  };
  function routeAction(act,key,index){
    if(!demo&&active()){toast(tr('readonlyRoute'));return;}
    if(act==='mode'){
      ruleDraft.mode=key;openedSection=key==='selected'?'rules':'';
    }else if(act==='pickApps'){
      try{installed=demo?[['ru.yandex.yandexmaps','Яндекс Карты',true],['ru.rostel','Госуслуги',true],['com.android.chrome','Chrome',false]]:JSON.parse(api.applications());}
      catch(_){toast(tr('error'));return;}
      installed.sort((a,b)=>a[1].localeCompare(b[1],lang()));searchApps='';return go('appPicker');
    }else if(act==='deleteEntry'){
      ruleDraft[key].splice(Number(index),1);openedSection=key;
    }else if(act==='addEntry'){
      if(!addEntry(key,main.querySelector('[data-rule="'+key+'"]')))return;
      entryDrafts[key]='';openedSection=key;
    }else if(act==='apply'){
      for(const input of main.querySelectorAll('[data-rule]')){
        if(input.value.trim()&&!addEntry(input.dataset.rule,input))return;
      }
      if(ruleDraft.mode==='selected'&&!ruleDraft.rules.length){toast(tr('emptyRule'));return;}
      if(ruleDraft.mode==='apps'&&!ruleDraft.vpnApps.length){toast(tr('chooseOne'));return;}
      if(!demo){dispatch('routes',ruleDraft);return;}
      Object.assign(demoState.settings,ruleDraft);
      try{localStorage.setItem('bebes-demo-settings',JSON.stringify(demoState.settings));}catch(_){}
      return window.bebesRoutesSaved();
    }
    render(false);
  }
  function demoUI(){return H('demoTitle')+'<p class="muted">'+esc(tr('demoNote'))+'</p>'+legend('scenarios')+'<div class="card"><div class="split"><b>'+esc(tr('simNetwork'))+'</b>'+tag(tr(network?'available':'unavailable'))+'</div><p class="small tight">'+esc(tr(state.phase))+'</p><div class="actions">'+button(tr('drop'),'drop','outline',!network||!wanted)+button(tr('recover'),'recover','outline',network)+button(tr(active()?'disconnect':'connect'),active()?'stop':'connect','primary')+'</div></div><div class="group card"><h2>'+esc(tr('sub'))+'</h2><p class="small tight">'+esc(tr('count'))+' '+state.profiles.length+'</p><div class="actions">'+button(tr('failUpdate'),'failUpdate')+button(tr('updateOK'),'refresh')+'</div>'+(state.message?'<p class="small">'+esc(state.message)+'</p>':'')+'</div>'+(native?'<div class="actions">'+button(tr('leave'),'leaveDemo')+'</div>':'');}
  function demoQrUI(){return H('simQR')+'<div class="card"><h2>'+esc(tr('demo'))+'</h2><p class="muted tight">'+esc(tr('infoSim'))+'</p><div class="actions">'+button(tr('demoQR'),'sample','primary')+'</div></div>';}
  // Captured at 384 CSS pixels on Android using example profiles only.
  // Keep the focus outline and pointer separate from the localized screenshots.
  const callouts={
    nav:    [74, 139,9,106,52, 'M87 36H132m-11-10 11 10-11 10'],
    add:    [192,18,129,348,52,'M331 82Q331 104 300 127m1-15-1 15 15-1'],
    sub:    [116,192,62,171,42,'M348 18Q348 39 322 60m1-15-1 15 15-1'],
    paste:  [194,18,125,348,52,'M329 76Q329 99 301 123m1-15-1 15 15-1'],
    save:   [224,18,160,348,52,'M329 112Q329 134 301 158m1-15-1 15 15-1'],
    pick:   [190,18,41,348,68,'M259 9Q257 23 232 39m4-15-4 15 15 1'],
    connect:[181,18,124,348,52,'M329 73Q329 96 301 122m1-15-1 15 15-1']
  };
  const walk=[
    ['guideProfiles','guideCopy','guideSecret','nav','add'],
    ['guideType','guideTypeBody','guideSingle','sub'],
    ['guidePaste','guidePasteBody','guideQR','paste'],
    ['guideSave','guideSaveBody','guideReplace','save'],
    ['guidePick','guidePickBody','guideRefresh','pick'],
    ['guideConnect','guideConnectBody','guideSuccess','connect']
  ];
  let step=0;
  function shot(name){
    const [height,x,y,w,h,arrow]=callouts[name];
    const path='<path d="'+arrow+'" stroke-width="7" stroke="white"/><path d="'+arrow+'" stroke-width="4"/>';
    return '<div class="guide-shot '+name+'" aria-hidden="true"><img src="guide/'+lang()+'-'+name+'.png" width="768" height="'+height*2+'" alt="">'+
      '<svg viewBox="0 0 384 '+height+'" fill="none" stroke="#7941da" stroke-linecap="round" stroke-linejoin="round">'+
      '<rect x="'+x+'" y="'+y+'" width="'+w+'" height="'+h+'" rx="13" stroke-width="2.6"/>'+path+'</svg></div>';
  }
  function guide(){
    const [title,body,note,...pictures]=walk[step],last=step===walk.length-1;
    return '<section class="walkthrough"><div class="guide-count"><span>'+esc(tr('guideTitle'))+'</span><b>'+(step+1)+' / '+walk.length+'</b></div>'+
      '<div class="guide-progress" aria-hidden="true">'+walk.map((_,n)=>'<i'+(n<=step?' class="filled"':'')+'></i>').join('')+'</div>'+
      H(title)+'<p class="guide-body">'+esc(tr(body))+'</p>'+
      '<div class="guide-images">'+pictures.map(shot).join('')+'</div>'+
      '<p class="guide-note">'+icon(['lock','profiles','scan','sync','sync','tick'][step],18)+'<span>'+esc(tr(note))+'</span></p>'+
      '<div class="guide-actions">'+(step?'<button type="button" class="outline" aria-label="'+esc(tr('guidePrev'))+'" data-a="guidePrev">'+icon('back',22)+'</button>':'')+
      button(tr(last?(demo?'guideTry':'guideOpen'):'guideNext'),last?'guideOpen':'guideNext','primary')+'</div></section>';
  }
  function openGuideStep(n){
    step=Math.max(0,Math.min(walk.length-1,n));
    go('guide');
  }

  function diagnostics(){
    const s=state.speed||{}, stage=s.stage||'idle';
    const steps=['ping','down','up'], step=steps.indexOf(stage);
    const busy=step>=0, done=stage==='done';
    const unit=tr('mbps'), fmt=n=>n>=0&&Number.isFinite(n)?n.toLocaleString(lang(),{maximumFractionDigits:n<10?1:0}):'—';
    const route=s.route==='vpn'?'speedRouteVPN':s.route==='device'?'speedRouteDevice':null;
    const metrics=steps.map((key,i)=>'<div class="speed-metric '+key+(i===step?' measuring':'')+'"><span>'+icon(['clock','down','up'][i],15)+
      esc(tr(['testPing','download','upload'][i]))+'</span><strong>'+esc(fmt(s[key]))+'</strong><small>'+esc(i?unit:tr('ms'))+'</small></div>').join('');
    // Approximate per-device use cases from this short HTTP test.
    const uses=[['useWeb',s.down>=1&&s.ping<=500],['useHD',s.down>=5],['use4K',s.down>=25],
      ['useCalls',s.down>=3&&s.up>=3&&s.ping<=180],['useGames',s.down>=3&&s.up>=1&&s.ping<=80]];
    const suitability=uses.map(([label,good])=>'<div class="use-row"><span>'+esc(tr(label))+'</span><b class="'+(done?(good?'good':'limited'):'')+'">'+
      (done?esc(tr(good?'suitable':'limited')):'—')+'</b></div>').join('');
    const action=busy?'speed-cancel':'speed-start';
    return '<div class="tools-title">'+H('tools')+'<div class="tool-links">'+(!demo?'<button class="journal-link" data-a="lab">'+icon('lock',16)+esc(tr('labShort'))+'</button>':'')+'<button class="journal-link" data-a="log">'+icon('log',17)+esc(tr('log'))+'</button></div></div>'+
      '<section class="speed-card"><div class="speed-heading"><h2>'+esc(tr('speedTitle'))+'</h2><small>'+esc(route?tr(route)+' · Cloudflare':'Cloudflare')+'</small></div>'+
      '<div class="speed-grid">'+metrics+'</div><div class="speed-track" aria-hidden="true">'+steps.map((_,i)=>'<i class="'+(done||i<step?'complete':step===i?'current':'')+'"></i>').join('')+'</div>'+
      '<div class="speed-status" role="status">'+esc(tr(demo?'speedDemo':({idle:'speedBudget',ping:'testingPing',down:'testingDown',up:'testingUp',done:'speedFinished',failed:'speedFailed',cancelled:'speedCancelled'})[stage]||'speedBudget'))+'</div>'+
      button(tr(busy?'stopTest':done?'againTest':'startTest'),action,busy?'outline':'primary',demo)+'</section>'+
      '<section class="speed-uses"><h2>'+esc(tr('suitability'))+'</h2>'+suitability+'</section>';
  }

  function labPage(){return H('labTitle')+button(tr('labCheck'),'lab-check','primary',state.busy)+
      button(tr('externalUDP'),'udp-check','outline',state.busy||active())+button(tr('log'),'log','outline',false);}
  const pages={guide,lab:labPage,home,profiles,tools:diagnostics,editProfile:profileForm,deleteProfile:profileForm,log:journal,settings,language,routes,appPicker,import:importer,review,scenario:demoUI,demoQR:demoQrUI};
  function render(reset){read();
    if(!demo&&state.settings.chooseLanguage){
      document.documentElement.dataset.page='welcome';
      document.documentElement.dataset.theme=state.settings.theme;
      document.documentElement.lang='en';
      header.hidden=tabs.hidden=true;
      main.innerHTML=language(true);
      return;
    }
    header.hidden=tabs.hidden=false;
    document.documentElement.dataset.page=page;document.documentElement.dataset.theme=state.settings.theme==='dark'?'dark':'light';document.documentElement.lang=lang()==='zh'?'zh-Hans':lang();document.querySelector('meta[name=theme-color]').content=state.settings.theme==='dark'?'#211a2b':'#f7f8fb';headerUI();main.innerHTML=(pages[page]||home)();const input=main.querySelector('#url');if(input)input.classList.add('field');if(reset){window.scrollTo(0,0);main.focus({preventScroll:true});}}
  function dispatch(act,args={}){if(!native||demo)return;try{api.act(act,JSON.stringify(args));}catch(_){toast(tr('error'));}setTimeout(window.refreshBebes,35);}
  function setKey(k,v){if(demo){demoState.settings[k]=v;try{localStorage.setItem('bebes-demo-settings',JSON.stringify(demoState.settings));}catch(_){}render(false);}else dispatch('set',{key:k,value:v});}
  function log(k){demoState.events.unshift(new Date().toLocaleTimeString(lang())+'   '+tr(k));demoState.events.length=Math.min(35,demoState.events.length);}
  function nowOnline(){demoState.phase='online';demoState.message='';demoState.host=(selected()||{}).host||'studio.example';demoState.ping=24;log('demoConnected');render(false);}
  function startDemoSession(){clearTimeout(timer);wanted=true;demoState.seconds=demoState.up=demoState.down=0;history=[];if(!network){demoState.phase=demoState.settings.guard?'blocked':demoState.settings.reconnect?'retry':'error';demoState.message=tr('noNet');return;}demoState.phase='connecting';demoState.message='';timer=setTimeout(()=>{if(demo&&wanted&&network)nowOnline();},450);}
  function stopDemoSession(){wanted=false;clearTimeout(timer);demoState.phase='idle';demoState.ping=-1;demoState.downRate=demoState.upRate=0;demoState.message='';log('demoStopped');history=[];}
  function setDemo(on){if(on&&native&&active()){toast(tr('demoWarn'));return;}demo=on;history=[];lastSample=0;prevStamp='';liveStamp='';pendingJump=false;draft='';if(!on){wanted=false;clearTimeout(timer);demoState.phase='idle';}tab('home');}
  function sample(){const sub=kind==='sub';demoPending={kind,host:'office.example',count:sub?2:1,skipped:sub?1:0,names:sub?[tr('office'),tr('backup')]:[tr('office')]};demoState.pending=demoPending;go('review');}
  function validRule(value){const m=/^(\d{1,3}(?:\.\d{1,3}){3})(?:\/(\d{1,2}))?$/.exec(value);return Boolean(m&&m[1].split('.').every(x=>String(Number(x))===x&&Number(x)<=255)&&(!m[2]||(String(Number(m[2]))===m[2]&&Number(m[2])<=32)));}
  let pendingJump=false,awaitingConfirm=false,dismissed='';
  function handle(a){
    const parts=a.split(':'),act=parts[0],key=parts[1];read();
    if(!demo&&state.settings.chooseLanguage){
      if(act==='lang'&&languages.some(([code])=>code===key)){
        prevStamp='';dispatch('set',{key:'lang',value:key});
      }
      return;
    }
    if(act==='tab'){if(page==='review'&&!demo){dismissed=JSON.stringify(state.pending);dispatch('cancel');}pendingJump=false;awaitingConfirm=false;return tab(key);}
    if(['edit','delete','more','commitEdit','commitDelete'].includes(act))return profileAction(act,key);
    if(act==='guide')return openGuideStep(0);
    if(act==='guidePrev'||act==='guideNext')return openGuideStep(step+(act==='guideNext'?1:-1));
    if(act==='guideOpen'){
      kind='sub';draft='';tab('profiles');return go('import');
    }
    if(act==='log')return go('log');
    if(act==='lab')return go('lab');
    if(act==='udp-check'||act==='peer-forget'||act==='lab-check'||act==='speed-start'||act==='speed-cancel'){if(!demo)dispatch(act);return;}
    if(act==='back')return window.backBebes();
    if(act==='settings'||act==='language'||act==='scenario')return go(act);
    if(act==='routes')return startRoutes();
    if(act==='enterDemo'||act==='leaveDemo')return setDemo(act==='enterDemo');
    if(act==='lang'||act==='theme'){setKey(act,key);if(act==='lang')window.backBebes();return;}
    if(act==='toggle'){if(!demo&&active()){toast(tr('readonlyRoute'));return;}setKey(key,!state.settings[key]);return;}
    if(act==='import'){draft='';kind='profile';return go('import');}
    if(act==='kind'){kind=key;draft='';return render(false);}
    if(['mode','pickApps','deleteEntry','addEntry','apply'].includes(act))return routeAction(act,key,parts[2]);
    if(act==='profile'){const p=state.profiles.find(item=>item.id===key);if(!p)return;if(openProfile){revealProfile('');return;}if(active()&&state.selected!==p.id){toast(tr('readonlyRoute'));return;}if(demo){demoState.selected=p.id;tab('home');}else{dispatch('select',{id:p.id});tab('home');}return;}
    if(act==='gateway-check'&&!demo&&!active()&&!state.busy){dispatch(act);tab('tools');go('log');return;}
    if(act==='connect'||act==='stop'){if(!demo)dispatch(act);else{if(act==='connect')startDemoSession();else stopDemoSession();render(false);}return;}
    if(act==='camera'||act==='photo'||act==='file'){if(demo)return go('demoQR');pendingJump=true;dispatch(act,{kind});return;}
    if(act==='sample')return sample();
    if(act==='paste'){pendingJump=true;dispatch('paste',{kind});return;}
    if(act==='parse'){if(demo){if(!(kind==='profile'?/^bebes:\/\//:/^https:\/\//).test(draft.trim())){toast(tr('invalidLink'));return;}sample();}else{pendingJump=true;dispatch('link',{kind,url:draft.trim()});}return;}
    if(act==='cancel'||act==='confirm'){
      pendingJump=false;if(!demo&&act==='confirm'){awaitingConfirm=true;dispatch('confirm');return;}dismissed=JSON.stringify(state.pending);if(demo){if(act==='confirm'&&demoPending){for(const [i,name] of demoPending.names.entries()){let id='d-added-'+i;let p={id,name,host:i?'backup.example':'office.example'};demoState.profiles=demoState.profiles.filter(q=>q.id!==id).concat(p);if(demoPending.kind==='profile'&&!active())demoState.selected=id;}if(demoPending.kind==='sub'){demoState.subscriptionHost=demoPending.host;demoState.updated=Date.now();}log('profileAdded');}demoState.pending=demoPending=null;}else dispatch(act);
      draft='';if(act==='cancel'){page='import';stack=['profiles'];render(true);}else tab('profiles');return;
    }
    if(act==='refresh'||act==='failUpdate'){if(!demo){dispatch('refresh');return;}const k=act==='refresh'?'fresh':'failed';if(act==='refresh')demoState.updated=Date.now();demoState.message=tr(k);log(k);toast(tr(k));render(false);return;}
    if(act==='drop'&&demo&&wanted){network=false;clearTimeout(timer);demoState.phase=demoState.settings.guard?'blocked':demoState.settings.reconnect?'retry':'error';if(!demoState.settings.reconnect&&!demoState.settings.guard)wanted=false;demoState.message=tr('dropped');demoState.ping=-1;demoState.downRate=demoState.upRate=0;log('dropped');render(false);return;}
    if(act==='recover'&&demo){network=true;log('restored');if(wanted&&demoState.settings.reconnect){demoState.phase='connecting';timer=setTimeout(()=>{if(wanted&&network&&demo)nowOnline();},500);}else if(!wanted)demoState.phase='idle';demoState.message=tr('restored');render(false);}
  }
  main.addEventListener('toggle',event=>{
    const node=event.target;
    if(node.dataset.section && node.isConnected && node.open) openedSection=node.dataset.section;
  },true);
  main.addEventListener('change',event=>{
    if(!ruleDraft || (!demo&&active()))return;
    if(event.target.id==='ru-direct')ruleDraft.ruDirect=event.target.checked;
    if(event.target.hasAttribute('data-app')&&!setApp(Number(event.target.dataset.app),event.target.checked))event.target.checked=!event.target.checked;
  });
  main.addEventListener('input',event=>{
    if(event.target.id==='app-search'){searchApps=event.target.value;main.querySelector('#app-list').innerHTML=appRows();}
    if(event.target.dataset.rule){openedSection=event.target.dataset.rule;entryDrafts[openedSection]=event.target.value;}
  });
  main.addEventListener('keydown',event=>{
    if(event.key==='Enter'&&event.target.dataset.rule){event.preventDefault();routeAction('addEntry',event.target.dataset.rule);}
  });
  document.addEventListener('click',event=>{const button=event.target.closest('[data-a]');if(button&&!button.disabled)handle(button.dataset.a);});
  document.addEventListener('input',event=>{if(event.target.id==='url'){draft=event.target.value;const b=main.querySelector('.form .actions button');if(b){b.dataset.a=draft.trim()?'parse':demo?'sample':'paste';b.textContent=tr(draft.trim()?'next':demo?'sample':'paste');}}});
  window.refreshBebes=function(){read();if(!demo&&state.settings.chooseLanguage){if(document.documentElement.dataset.page!=='welcome')render(true);return;}if(!state.pending){dismissed='';if(!demo&&awaitingConfirm&&!state.busy){awaitingConfirm=false;draft='';tab('profiles');return;}}if(!demo&&state.pending&&(pendingJump||((page==='home'||page==='profiles')&&JSON.stringify(state.pending)!==dismissed))&&page!=='review'){pendingJump=false;go('review');return;}
    const sampleStamp=Math.floor(Date.now()/1000);if(sampleStamp!==lastSample){lastSample=sampleStamp;if(state.phase==='online'){history.push([Math.max(0,state.downRate||0),Math.max(0,state.upRate||0)]);history=history.slice(-30);}else if(state.phase==='idle')history=[];}
    const stamp=JSON.stringify([page==='tools'?state.speed:null,state.phase,state.message,state.profiles,state.selected,state.subscriptionHost,state.updated,state.settings,state.events,state.pending,state.busy]);
    const metricStamp=[state.seconds,state.down,state.up,state.ping,lastSample].join(':');
    if(stamp!==prevStamp||(page==='home'&&state.phase==='online'&&metricStamp!==liveStamp)){if((page==='import'||page==='routes')&&document.activeElement&&['url','rule'].includes(document.activeElement.id)&&stamp===prevStamp)return;prevStamp=stamp;liveStamp=metricStamp;if(page==='editProfile'&&main.contains(document.activeElement)&&document.activeElement.matches('input,textarea'))return;render(false);}
  };
  setInterval(()=>{if(document.hidden)return;if(demo&&demoState.phase==='online'){const i=++demoState.seconds;demoState.downRate=Math.floor(860000+580000*(1+Math.sin(i*.63))+200000*(1+Math.cos(i*1.71)));demoState.upRate=Math.floor(123000+44000*Math.sin(i*.49));demoState.down+=demoState.downRate;demoState.up+=demoState.upRate;demoState.ping=24+Math.round(4*Math.sin(i*.83));}window.refreshBebes();},1000);
  document.addEventListener('visibilitychange',()=>{if(!document.hidden)window.refreshBebes();});
  read();render(false);window.refreshBebes();
})();
