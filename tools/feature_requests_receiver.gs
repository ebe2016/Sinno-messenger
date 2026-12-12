/*
 * File: tools/feature_requests_receiver.gs  (Google Apps Script, project "SINNOGRAM feature requests")
 * Purpose: Receives "Suggest a feature" requests from the SINNOGRAM app (A074) and records them in the
 *          "11 Feature requests" tab of "SINNOGRAM – Full History & Roadmap".
 * What it does: doPost takes JSON {token, id, text, method, version, phone, image (base64, optional), mime}.
 *               It refuses a wrong token, more than 40 requests in an hour, and text over 5000 characters
 *               (it is cut). A screenshot is saved in the Drive folder "SINNOGRAM feature screenshots" (the
 *               owner's Drive, not shared) and its link goes into the row. The same request id is never added
 *               twice, so the app can safely retry. Text starting with = + - @ is stored as plain text.
 *               doGet answers {ok:true} so the app can test the connection. setupToken (run once) makes the
 *               secret code and keeps it in Script Properties, so it is never written in this file.
 *               Deployed as a web app: Execute as me (iomarijani@gmail.com, owner of the roadmap sheet), Who has access: Anyone.
 * Created: 2026-12-11 (A074)
 */
var SHEET_ID = '17C0Pydk5yg15_fzlCAOSSTklVCdB70lWd7cUpPykXj0';
var TAB = '11 Feature requests';
var TOKEN = PropertiesService.getScriptProperties().getProperty('SINNOGRAM_TOKEN') || '';
var FOLDER_NAME = 'SINNOGRAM feature screenshots';
var MAX_PER_HOUR = 40;

// [P001] Reply as JSON
function out_(o) {
  return ContentService.createTextOutput(JSON.stringify(o)).setMimeType(ContentService.MimeType.JSON);
}

// [P002] Health check for the app's "Test connection"
function doGet() {
  return out_({ ok: true, app: 'SINNOGRAM feature requests' });
}

// [P003] Plain text in the sheet, never a formula
function safe_(s, max) {
  s = String(s == null ? '' : s).slice(0, max);
  return /^[=+\-@]/.test(s) ? "'" + s : s;
}

// [P004] The screenshots folder (made once)
function folder_() {
  var it = DriveApp.getFoldersByName(FOLDER_NAME);
  return it.hasNext() ? it.next() : DriveApp.createFolder(FOLDER_NAME);
}

// [P005] Record one request
function doPost(e) {
  var b;
  try { b = JSON.parse(e.postData.contents); } catch (err) { return out_({ ok: false, error: 'bad request' }); }
  if (!TOKEN || b.token !== TOKEN) return out_({ ok: false, error: 'denied' });
  var lock = LockService.getScriptLock();
  if (!lock.tryLock(20000)) return out_({ ok: false, error: 'busy, try again' });
  try {
    var props = PropertiesService.getScriptProperties();
    var hour = Utilities.formatDate(new Date(), 'Africa/Dar_es_Salaam', 'yyyyMMddHH');
    var count = Number(props.getProperty('n_' + hour) || 0);
    if (count >= MAX_PER_HOUR) return out_({ ok: false, error: 'too many requests this hour' });

    var sh = SpreadsheetApp.openById(SHEET_ID).getSheetByName(TAB);
    var id = String(b.id || '').replace(/[^A-Za-z0-9_-]/g, '').slice(0, 40);
    if (!id) return out_({ ok: false, error: 'no id' });
    var last = sh.getLastRow();
    if (last >= 2) {
      var ids = sh.getRange(2, 2, last - 1, 1).getValues().map(function (r) { return String(r[0]); });
      if (ids.indexOf(id) >= 0) return out_({ ok: true, duplicate: true });
    }

    var link = '';
    if (b.image) {
      var bytes = Utilities.base64Decode(String(b.image));
      if (bytes.length <= 6 * 1024 * 1024) {
        var mime = /^image\/(png|jpeg|webp)$/.test(b.mime) ? b.mime : 'image/png';
        var ext = mime === 'image/jpeg' ? '.jpg' : mime === 'image/webp' ? '.webp' : '.png';
        link = folder_().createFile(Utilities.newBlob(bytes, mime, id + ext)).getUrl();
      }
    }

    var when = Utilities.formatDate(new Date(), 'Africa/Dar_es_Salaam', 'yyyy-MM-dd HH:mm');
    sh.appendRow([when, id, safe_(b.text, 5000), safe_(b.method, 30), link,
      safe_(b.version, 20), safe_(b.phone, 60), 'New', '']);
    props.setProperty('n_' + hour, String(count + 1));
    return out_({ ok: true, row: sh.getLastRow() });
  } catch (err) {
    return out_({ ok: false, error: String(err).slice(0, 200) });
  } finally {
    lock.releaseLock();
  }
}

// [P006] Run once from the editor: makes the app's secret code (only if there is none yet), checks the sheet tab and
// the screenshots folder (so one Google approval covers what doPost needs) and writes the code to the log.
function setupToken() {
  var p = PropertiesService.getScriptProperties();
  var t = p.getProperty('SINNOGRAM_TOKEN');
  if (!t) {
    t = Utilities.getUuid().replace(/-/g, '') + Utilities.getUuid().replace(/-/g, '');
    p.setProperty('SINNOGRAM_TOKEN', t);
  }
  SpreadsheetApp.openById(SHEET_ID).getSheetByName(TAB).getName();
  folder_();
  Logger.log('SINNOGRAM_TOKEN=' + t);
}
