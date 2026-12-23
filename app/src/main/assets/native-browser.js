(function(global){
"use strict";
var deps = null;
var root = null;
var path = [];
var entries = [];
var initialized = false;

function $(selector){ return document.querySelector(selector); }

function show(){
  var start = $("#startView");
  var folder = $("#folderView");
  var single = $("#singleView");
  var settings = $("#settingsView");
  var telegram = $("#telegramView");
  var editor = $("#editorView");
  var choice = $("#downloadChoiceView");
  var view = $("#nativeBrowserView");
  if(start) start.hidden = true;
  if(folder) folder.hidden = true;
  if(single) single.hidden = true;
  if(settings) settings.hidden = true;
  if(telegram) telegram.hidden = true;
  if(editor) editor.hidden = true;
  if(choice) choice.hidden = true;
  if(view) view.hidden = false;
  global.scrollTo(0,0);
}

function render(){
  if(!root){ deps.showToast("اختر مجلداً أولاً"); return; }
  var currentPath = path.join("/");
  $("#nativeBrowserPath").textContent = currentPath || root.name || "المجلد الرئيسي";
  $("#nativeBrowserTitle").textContent = path.length ? path[path.length-1] : (root.name || "متصفح الملفات");
  $("#nativeBrowserList").innerHTML = '<div style="padding:18px;text-align:center">جارٍ قراءة المجلد...</div>';
  $("#nativeBrowserEmpty").hidden = true;
  deps.call("listDirectory",{treeUri:root.uri,path:currentPath}).then(function(result){
    entries = result.entries || [];
    renderEntries();
  }).catch(function(err){
    $("#nativeBrowserList").innerHTML = "";
    $("#nativeBrowserEmpty").hidden = false;
    deps.showToast((err && err.message) || "تعذر عرض محتويات المجلد");
  });
}

function renderEntries(){
  var list = $("#nativeBrowserList");
  list.innerHTML = "";
  var query = ($("#nativeBrowserSearch").value || "").trim().toLowerCase();
  var filtered = entries.filter(function(entry){
    return !query || String(entry.name || "").toLowerCase().indexOf(query) >= 0;
  });
  $("#nativeBrowserEmpty").hidden = filtered.length !== 0;
  filtered.forEach(function(entry){
    var row = document.createElement("button");
    row.type = "button";
    row.className = "big-btn";
    row.style.cssText = "width:100%;display:flex;align-items:center;justify-content:flex-start;gap:12px;margin:6px 0;text-align:right;min-height:54px";
    var icon = document.createElement("span");
    icon.textContent = entry.directory ? "📁" : "📄";
    icon.style.fontSize = "22px";
    var label = document.createElement("span");
    label.textContent = entry.name;
    label.style.cssText = "overflow-wrap:anywhere;flex:1;text-align:right";
    var meta = document.createElement("small");
    meta.textContent = entry.directory ? "مجلد" :
      (String(entry.name).split(".").pop().toUpperCase() + " · " + Math.max(1,Math.round((entry.size||0)/1024)) + " KB");
    row.appendChild(icon);
    row.appendChild(label);
    row.appendChild(meta);
    row.addEventListener("click",function(){
      if(entry.directory){
        path.push(entry.name);
        $("#nativeBrowserSearch").value = "";
        render();
        return;
      }
      if(!/\.json$/i.test(entry.name)){
        deps.showToast("هذا الملف ظاهر في المتصفح، لكن المحرر يدعم ملفات JSON فقط");
        return;
      }
      deps.call("readText",{uri:entry.uri}).then(function(content){
        var file = new File([content],entry.name,{type:"application/json"});
        deps.loadFiles([{file:file,name:entry.name,relPath:entry.name,parent:null}],entry.name,null,false);
        $("#nativeBrowserView").hidden = true;
        deps.openEditor(0,true);
      }).catch(function(err){
        deps.showToast((err && err.message) || "تعذرت قراءة الملف");
      });
    });
    list.appendChild(row);
  });
}

function chooseRoot(){
  deps.call("pickFolder",{}).then(function(result){
    if(!result || !result.uri) throw new Error("لم يتم إرجاع مجلد صالح من أندرويد");
    root = {uri:result.uri,name:result.name || "مجلد"};
    path = [];
    try { localStorage.setItem("lottie-native-last",JSON.stringify(root)); } catch(e){}
    show();
    render();
  }).catch(function(err){
    if(err && err.message !== "cancelled") deps.showToast(err.message || "تعذر اختيار المجلد");
  });
}

function goUp(){
  var view = $("#nativeBrowserView");
  if(!view || view.hidden) return false;
  if(path.length){ path.pop(); render(); }
  else deps.goStart();
  return true;
}

function init(options){
  if(initialized) return;
  deps = options || {};
  initialized = true;
  if(!deps.native || typeof deps.call !== "function"){
    return;
  }
  $("#nativeBrowserSearch").addEventListener("input",renderEntries);
  $("#nativeBrowserBack").addEventListener("click",function(){ deps.goStart(); });
  $("#nativeBrowserUp").addEventListener("click",goUp);
  $("#nativeBrowserChoose").addEventListener("click",chooseRoot);
  global.__nativeBrowserGoUp = goUp;
}

function open(){
  if(!deps || !deps.native){
    if(deps && deps.showToast) deps.showToast("متصفح الملفات الداخلي يعمل داخل تطبيق أندرويد فقط");
    return;
  }
  chooseRoot();
}

global.NativeBrowser = {init:init,open:open,goUp:goUp};
})(window);
