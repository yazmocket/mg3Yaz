package app.layby

import org.json.JSONObject

/** JavaScript snippets injected into the web pages. */
object Js {

    /** Skips/hides YouTube ads (best effort — YouTube changes often). */


    /**
     * Every 15 s, if a real programme (not an ad, longer than a minute) is playing,
     * reports title, artwork and position to the app for the "Continue watching" row.
     */
    const val WATCH_TRACKER = """
(function(){ if(window.__chW) return; window.__chW=1;
 setInterval(function(){ try{
   if(document.querySelector('.ad-showing')) return;
   var vs=document.querySelectorAll('video'), v=null;
   for(var i=0;i<vs.length;i++){ var x=vs[i]; if(!x.paused && x.currentTime>20 && (x.duration>60 || !isFinite(x.duration))){ v=x; break; } }
   if(!v) return;
   var m=navigator.mediaSession && navigator.mediaSession.metadata;
   var t=(m && m.title) || document.title || '';
   var s=(m && (m.album || m.artist)) || '';
   var art=(m && m.artwork && m.artwork.length) ? m.artwork[m.artwork.length-1].src : '';
   var og=document.querySelector('meta[property="og:image"]');
   var ogt=document.querySelector('meta[property="og:title"]');
   CarHubBridge.watching(location.href, t, s || (ogt ? ogt.content : ''), art || (og ? og.content : ''),
     Math.floor(v.currentTime), isFinite(v.duration) ? Math.floor(v.duration) : 0);
 }catch(e){} },15000);
})();"""

    /** Makes the biggest video fill the screen; run again to undo. */
    const val FILL_VIDEO = """
(function(){ var s=document.getElementById('__chFill');
 if(s){ s.remove(); return 'off'; }
 var vs=Array.prototype.slice.call(document.querySelectorAll('video'));
 if(!vs.length) return 'none';
 vs.sort(function(a,b){ return b.clientWidth*b.clientHeight - a.clientWidth*a.clientHeight; });
 vs[0].setAttribute('data-chfill','1');
 s=document.createElement('style'); s.id='__chFill';
 s.textContent='video[data-chfill]{position:fixed!important;inset:0!important;width:100vw!important;height:100vh!important;max-width:none!important;max-height:none!important;z-index:2147483647!important;background:#000!important;object-fit:contain!important}html,body{overflow:hidden!important}';
 document.documentElement.appendChild(s); return 'on';
})()"""

    /**
     * The song's video on the Spotify screen: the video fills its area, centred, over the rest of the page.
     * Safe to run again and again (it never undoes itself, unlike FILL_VIDEO): it follows YouTube swapping
     * the video element, opens the first result on a search page, and makes a tap on the video play/pause.
     * Returns "playing", "paused", "results" or "none".
     */
    const val VIDEO_MODE = """
(function(){
 if(location.pathname.indexOf('/results')==0){ var a=document.querySelector('a[href*="/watch?v="]'); if(a&&!window.__lbGo){ window.__lbGo=1; location.href=a.href; } return 'results'; }
 var vs=Array.prototype.slice.call(document.querySelectorAll('video')); if(!vs.length) return 'none';
 vs.sort(function(a,b){ return b.clientWidth*b.clientHeight - a.clientWidth*a.clientHeight; });
 var v=document.querySelector('video[data-chfill]')||vs[0];
 if(!v.hasAttribute('data-chfill')) v.setAttribute('data-chfill','1');
 if(!document.getElementById('__chFill')){ var s=document.createElement('style'); s.id='__chFill';
  s.textContent='video[data-chfill]{position:fixed!important;inset:0!important;left:0!important;top:0!important;width:100vw!important;height:100vh!important;max-width:none!important;max-height:none!important;margin:0!important;transform:none!important;z-index:2147483647!important;background:#000!important;object-fit:contain!important}html,body{overflow:hidden!important;background:#000!important}';
  document.documentElement.appendChild(s); }
 if(!v.__lbTap){ v.__lbTap=1; v.addEventListener('click',function(e){ e.preventDefault(); e.stopPropagation(); if(v.paused) v.play(); else v.pause(); },true); }
 if(v.paused && !v.__lbAuto){ v.__lbAuto=1; try{ v.play(); }catch(e){} }
 return v.paused?'paused':'playing';
})()"""

    const val PAUSE_ALL = """
(function(){ document.querySelectorAll('video,audio').forEach(function(x){ try{ x.pause(); }catch(e){} }); })()"""

    const val PLAY_PAUSE = """
(function(){ var v=Array.prototype.slice.call(document.querySelectorAll('video,audio'));
 var p=v.filter(function(x){return !x.paused;})[0];
 if(p) p.pause(); else if(v[0]) v[0].play();
})()"""

    /**
     * Car screen: tapping a text box (sign-in email, search…) opens the car's keyboard. Only right after a
     * tap, so a page that puts the cursor in a box by itself doesn't pop the keyboard up.
     */
    const val KEYBOARD_HOOK = """
(function(){ if(window.__laybyKeys||!window.LaybyCarKeys) return; window.__laybyKeys=1; var t=0;
 ['touchstart','pointerdown','mousedown'].forEach(function(e){ document.addEventListener(e,function(){ t=Date.now(); },true); });
 document.addEventListener('focusin',function(ev){ var e=ev.target; if(!e||Date.now()-t>1500) return;
  var ok=e.isContentEditable||e.tagName=='TEXTAREA'||(e.tagName=='INPUT'&&/^(text|search|email|url|tel|number|password|)$/i.test(e.type||''));
  if(ok&&!e.readOnly&&!e.disabled){ try{ LaybyCarKeys.focused(); }catch(x){} } },true);
})()"""

    const val PLAY = """
(function(){ var v=document.querySelector('video')||document.querySelector('audio'); if(v&&v.paused){ try{ v.play(); }catch(e){} } })()"""

    /**
     * Resume playback after reopening the last page at a new car session: play the video/audio if it is there,
     * otherwise (YouTube TV lands on the watch page paused) send an "OK/Enter" so the TV player starts. Safe to
     * run several times. Returns "playing", "paused", "enter" or "none".
     */
    const val RESUME_PLAY = """
(function(){ try{
   var v=document.querySelector('video')||document.querySelector('audio');
   if(v){ if(v.paused){ try{ v.play(); }catch(e){} } return v.paused?'paused':'playing'; }
   var el=document.activeElement||document.body;
   ['keydown','keyup'].forEach(function(k){
     var e=new KeyboardEvent(k,{key:'Enter',code:'Enter',keyCode:13,which:13,bubbles:true});
     el.dispatchEvent(e); document.dispatchEvent(e);
   });
   return 'enter';
 }catch(e){ return 'none'; } })()"""

    /** True while a video or sound on the page is playing (for the car's media buttons). */
    const val IS_PLAYING = """
(function(){ return Array.prototype.slice.call(document.querySelectorAll('video,audio')).some(function(x){ return !x.paused && !x.ended && x.readyState>2; }); })()"""

    /**
     * The current video's thumbnail URL (for CockpitYaz's media card next to Maps); '' if none.
     * YouTube TV doesn't fill navigator.mediaSession.metadata.artwork, but its URL carries the video id
     * (#/watch?v=ID), so build the thumbnail from that first; fall back to mediaSession / og:image elsewhere.
     */
    const val MEDIA_ART = """
(function(){ try{
   var v=(location.href.match(/[?&#]v=([\w-]{6,})/)||[])[1];
   if(v) return 'https://i.ytimg.com/vi/'+v+'/hqdefault.jpg';
   var m=navigator.mediaSession && navigator.mediaSession.metadata;
   var a=(m && m.artwork && m.artwork.length) ? m.artwork[m.artwork.length-1].src : '';
   if(!a){ var og=document.querySelector('meta[property="og:image"]'); a=og?og.content:''; }
   return a||''; }catch(e){ return ''; } })()"""

    /** Jumps forward (or back, with a negative number) in the video that's playing. */
    fun seekBy(seconds: Int): String = """
(function(n){ var v=Array.prototype.slice.call(document.querySelectorAll('video,audio')).filter(function(x){return !x.paused;})[0]||document.querySelector('video');
 if(v){ try{ v.currentTime=Math.max(0,v.currentTime+n); }catch(e){} } })($seconds)"""

    /** Puts text into the field you last tapped on the page and presses Enter. Returns true if there was one. */
    fun typeInto(text: String): String = """
(function(t){ var e=document.activeElement;
 if(!e || !(e.tagName=='INPUT' || e.tagName=='TEXTAREA' || e.isContentEditable)) return false;
 if(e.isContentEditable){ e.textContent=t; }
 else { var proto = e.tagName=='TEXTAREA' ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
        Object.getOwnPropertyDescriptor(proto,'value').set.call(e,t); }
 e.dispatchEvent(new Event('input',{bubbles:true})); e.dispatchEvent(new Event('change',{bubbles:true}));
 ['keydown','keypress','keyup'].forEach(function(k){ e.dispatchEvent(new KeyboardEvent(k,{key:'Enter',code:'Enter',keyCode:13,which:13,bubbles:true})); });
 if(e.form){ try{ if(e.form.requestSubmit) e.form.requestSubmit(); else e.form.submit(); }catch(x){} }
 return true;
})(${JSONObject.quote(text)})"""
}
