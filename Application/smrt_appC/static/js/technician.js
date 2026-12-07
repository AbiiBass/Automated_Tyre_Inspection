/* ==========================================================================
   SMRT Technician App Logic
   ========================================================================== */

let currentStep = 1;
let selectedType = null;
let plateImageData = null;
let odometerImageData = null;
let editingId = null;
let tyreValues = {};
let tyreReadings = {};   // ESP32 only: { FL: [r1..rN, avg] } any N, last = average  (manual tyres have no entry)
let espPendingCode = null; // a field that has asked the server to listen but hasn't heard back yet
let espListen = null;    // { token, code, timer } while a field is waiting for the ESP32
let routeType = 'feeder';
let activeCameraMode = null; // 'plate' | 'odometer'
let mediaStream = null;

const CFG = window.VEHICLE_CONFIG;

/* ---------------------------- Toast helper ---------------------------- */
function showToast(msg, isError) {
  const t = document.getElementById('toast');
  t.textContent = msg;
  t.classList.toggle('error', !!isError);
  t.classList.add('show');
  setTimeout(() => t.classList.remove('show'), 2600);
}

/* ---------------------------- Card menu ---------------------------- */
let openMenuId = null;
function toggleMenu(evt, id) {
  evt.stopPropagation();
  document.querySelectorAll('.card-menu-popover.open').forEach(el => {
    if (el.id !== `menu-${id}`) el.classList.remove('open');
  });
  const el = document.getElementById(`menu-${id}`);
  el.classList.toggle('open');
  openMenuId = el.classList.contains('open') ? id : null;
}
document.addEventListener('click', () => {
  document.querySelectorAll('.card-menu-popover.open').forEach(el => el.classList.remove('open'));
});

/* ---------------------------- Wizard open/close ---------------------------- */
function resetWizardState() {
  currentStep = 1;
  selectedType = null;
  plateImageData = null;
  odometerImageData = null;
  editingId = null;
  tyreValues = {};
  tyreReadings = {};
  stopEspListening(true);
  routeType = 'feeder';
  document.getElementById('wizard-title').textContent = 'New Inspection';
  document.querySelectorAll('.type-card').forEach(c => c.classList.remove('selected'));
  document.getElementById('plate-preview').style.display = 'none';
  document.getElementById('odometer-preview').style.display = 'none';
  document.getElementById('plate-preview').src = '';
  document.getElementById('odometer-preview').src = '';
  updateRouteTypeUI();
  showStep(1);
}

function openAddWizard() {
  resetWizardState();
  document.getElementById('wizard-overlay').classList.add('open');
}

function closeWizard() {
  stopEspListening(true);
  document.getElementById('wizard-overlay').classList.remove('open');
}

function showStep(step) {
  currentStep = step;
  document.getElementById('step-1').style.display = step === 1 ? 'block' : 'none';
  document.getElementById('step-2').style.display = step === 2 ? 'block' : 'none';
  document.querySelectorAll('.step-progress .seg').forEach(seg => {
    const s = parseInt(seg.dataset.step, 10);
    seg.classList.toggle('active', s === step);
    seg.classList.toggle('done', s < step);
  });
  document.getElementById('back-btn').style.display = step === 2 ? 'inline-flex' : 'none';
  document.getElementById('complete-btn').style.display = step === 2 ? 'inline-flex' : 'none';
  document.getElementById('wizard-body').scrollTop = 0;
}

function goBackStep() {
  showStep(1);
}

function selectType(type) {
  selectedType = type;
  document.querySelectorAll('.type-card').forEach(c => {
    c.classList.toggle('selected', c.dataset.type === type);
  });
  // small delay so the user sees the selection highlight before advancing
  setTimeout(() => {
    buildTyreUI(type);
    updateRouteTypeUI();
    showStep(2);
  }, 150);
}

/* ---------------------------- Bus route type (Trunk / Feeder) ---------------------------- */
function selectRouteType(type) {
  routeType = type;
  const input = document.getElementById('route-slider-input');
  if (input) input.checked = (type === 'trunk');
  document.getElementById('route-label-feeder').classList.toggle('active', type === 'feeder');
  document.getElementById('route-label-trunk').classList.toggle('active', type === 'trunk');
}

function onRouteSliderChange(checkboxEl) {
  selectRouteType(checkboxEl.checked ? 'trunk' : 'feeder');
}

function updateRouteTypeUI() {
  const cfg = selectedType ? CFG[selectedType] : null;
  const showRoute = !!(cfg && cfg.has_route_type);
  const section = document.getElementById('route-type-section');
  section.style.display = showRoute ? 'block' : 'none';

  selectRouteType(routeType);

  // Renumber the steps that follow, since the route-type question only
  // appears for buses/double-decker buses.
  document.getElementById('tyre-step-num').textContent = showRoute ? '4' : '3';
  document.getElementById('last-edited-step-num').textContent = showRoute ? '5' : '4';
}

/* ---------------------------- Tyre diagram + inputs ---------------------------- */
function buildTyreUI(type) {
  const cfg = CFG[type];
  const diagram = document.getElementById('tyre-diagram');
  const inputs = document.getElementById('tyre-inputs');
  diagram.innerHTML = '';
  inputs.innerHTML = '';

  cfg.rows.forEach(rowCfg => {
    // --- diagram row ---
    const rowLabelMini = document.createElement('div');
    rowLabelMini.className = 'row-label-mini';
    rowLabelMini.textContent = rowCfg.row;
    diagram.appendChild(rowLabelMini);

    const chassisRow = document.createElement('div');
    chassisRow.className = 'chassis-row';

    const leftGroup = document.createElement('div');
    leftGroup.className = 'side-group';
    rowCfg.left.forEach(t => leftGroup.appendChild(makeTyreDot(t)));

    const chassisBody = document.createElement('div');
    chassisBody.className = 'chassis-body';

    const rightGroup = document.createElement('div');
    rightGroup.className = 'side-group';
    rowCfg.right.forEach(t => rightGroup.appendChild(makeTyreDot(t)));

    chassisRow.appendChild(leftGroup);
    chassisRow.appendChild(chassisBody);
    chassisRow.appendChild(rightGroup);
    diagram.appendChild(chassisRow);

    // --- input row ---
    const rowGroup = document.createElement('div');
    rowGroup.className = 'tyre-row-group';

    const rowLabel = document.createElement('div');
    rowLabel.className = 'row-label';
    rowLabel.textContent = rowCfg.row + ' Axle';
    rowGroup.appendChild(rowLabel);

    const cols = document.createElement('div');
    cols.className = 'tyre-row-cols';

    [rowCfg.left, rowCfg.right].forEach(sideList => {
      const sideWrap = document.createElement('div');
      sideWrap.className = 'side-inputs';
      sideList.forEach(t => {
        sideWrap.appendChild(buildTyreField(t));
      });
      cols.appendChild(sideWrap);
    });

    rowGroup.appendChild(cols);
    inputs.appendChild(rowGroup);
  });
}

/* A tyre in the diagram. Tapping it is the same as tapping that tyre's text box: the box gets
   focus (so the matching tyre lights up and the page starts listening for the gauge). */
function makeTyreDot(t) {
  const dot = document.createElement('div');
  dot.className = 'tyre-dot';
  dot.id = `dot-${t.code}`;
  dot.setAttribute('role', 'button');
  dot.setAttribute('aria-label', `Select the ${t.label} tyre`);
  dot.title = t.label;
  dot.tabIndex = 0;
  dot.addEventListener('click', () => focusTyreField(t.code));
  dot.addEventListener('keydown', e => {
    if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); focusTyreField(t.code); }
  });
  return dot;
}

function focusTyreField(code) {
  const input = document.getElementById(`input-${code}`);
  if (!input) return;
  highlightTyre(code);                    // (a box that is already focused fires no new focus event)
  input.focus();                          // -> the box's own focus handler starts listening
  if (input.scrollIntoView) input.scrollIntoView({ block: 'nearest', behavior: 'smooth' });
}

function buildTyreField(tyre) {
  const field = document.createElement('div');
  field.className = 'tyre-field';

  const label = document.createElement('label');
  label.htmlFor = `input-${tyre.code}`;
  label.textContent = tyre.label;

  const wrap = document.createElement('div');
  wrap.className = 'input-wrap';

  const input = document.createElement('input');
  input.type = 'number';
  input.step = '0.01';
  input.min = '0';
  input.max = '30';
  input.id = `input-${tyre.code}`;
  input.placeholder = '0.00';
  input.inputMode = 'decimal';
  if (tyreValues[tyre.code] !== undefined) input.value = tyreValues[tyre.code];

  // Tapping a field = "I'm about to measure this tyre". The page starts
  // listening for the ESP32; typing a number by hand is still allowed.
  input.addEventListener('focus', () => {
    highlightTyre(tyre.code);
    startEspListening(tyre.code);
  });
  // A box that already holds an ESP32 value keeps listening for a newer one
  // only while it stays selected; tapping away ends it. (A box that has NOT
  // received anything yet keeps waiting, so dismissing the phone keyboard
  // doesn't cancel a measurement you're about to take.)
  input.addEventListener('blur', () => {
    const st = document.getElementById(`esp-status-${tyre.code}`);
    if (st && st.classList.contains('nodevice')) setEspStatus(tyre.code, idleEspState(tyre.code));
    // Leaving a box that already holds a value (from the gauge OR typed by hand) ends the listening.
    if (espListen && espListen.code === tyre.code && (tyreReadings[tyre.code] || hasManualValue(tyre.code))) {
      stopEspListening(true);
    }
  });
  input.addEventListener('input', () => {
    tyreValues[tyre.code] = input.value;
    // Typing by hand turns this tyre back into a plain manual entry.
    delete tyreReadings[tyre.code];
    if (espListen && espListen.code === tyre.code) stopEspListening(true);
    setEspStatus(tyre.code, idleEspState(tyre.code));      // typed value -> "Manually Added"; emptied box -> nothing
  });

  const unit = document.createElement('span');
  unit.className = 'unit';
  unit.textContent = 'mm';

  const status = document.createElement('div');
  status.className = 'esp-status';
  status.id = `esp-status-${tyre.code}`;

  wrap.appendChild(input);
  wrap.appendChild(unit);
  field.appendChild(label);
  field.appendChild(wrap);
  field.appendChild(status);

  // Edit mode: show what each box already holds (the element isn't in the page yet, so draw into it directly).
  const initial = idleEspState(tyre.code);
  if (initial !== 'none') renderEspStatus(status, tyre.code, initial);
  return field;
}

/* ---------------------------- ESP32 listening ---------------------------- */
/* What a tyre box says when it is NOT waiting for the gauge:
     received  - the value came from the gauge (green  "Received")
     manual    - the value was typed by hand        (orange "Manually Added")
     none      - the box is empty */
function hasManualValue(code) {
  const v = tyreValues[code];
  return !tyreReadings[code] && v !== undefined && v !== null && String(v).trim() !== '' && !isNaN(parseFloat(v));
}
function idleEspState(code) {
  if (tyreReadings[code]) return 'received';
  return hasManualValue(code) ? 'manual' : 'none';
}

function setEspStatus(code, state) {
  const el = document.getElementById(`esp-status-${code}`);
  if (!el) return;
  renderEspStatus(el, code, state);
}

function renderEspStatus(el, code, state) {
  el.className = 'esp-status' + (state === 'none' ? '' : ` show ${state}`);
  if (state === 'listening') {
    el.innerHTML = '<span class="esp-pulse"></span> Listening for ' + (deviceLabel(currentDevice) || 'ESP32') + '… measure now';
  } else if (state === 'nodevice') {
    el.innerHTML = '<i class="fa fa-exclamation-circle" aria-hidden="true"></i> No device selected \u2014 choose one on the home page, or type the value';
  } else if (state === 'received') {
    const live = espListen && espListen.code === code;
    const n = Math.max(0, ((tyreReadings[code] || []).length) - 1);      // everything before the average
    el.innerHTML = '<i class="fa fa-check" aria-hidden="true"></i> <strong>Received</strong>' +
      (n ? ' <span class="esp-detail">\u00B7 average of ' + n + (n === 1 ? ' reading' : ' readings') + '</span>' : '') +
      (live ? ' <span class="esp-live"><span class="esp-pulse"></span> listening for a new one</span>' : '');
  } else if (state === 'manual') {
    el.innerHTML = '<i class="fa fa-check" aria-hidden="true"></i> <strong>Manually Added</strong>';
  } else {
    el.innerHTML = '';
  }
}

async function startEspListening(code) {
  if (espListen && espListen.code === code) return;        // already listening here
  if (espPendingCode === code) return;                     // arm request already in flight
  stopEspListening(true);                                  // only one field listens at a time
  if (!currentDevice) {                                    // no gauge chosen on the home page
    setEspStatus(code, 'nodevice');
    return;
  }
  espPendingCode = code;
  if (!tyreReadings[code]) setEspStatus(code, 'listening');
  try {
    const res = await fetch('/technician/esp/arm', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ tyre: code })
    });
    const data = await res.json();
    if (!res.ok) {
      if (data.code === 'no_device') {                     // session lost the device (e.g. server restart)
        currentDevice = '';
        updateDeviceStatus();
        espPendingCode = null;
        setEspStatus(code, 'nodevice');
        return;
      }
      throw new Error(data.error || 'Could not start listening');
    }
    if (espPendingCode !== code) {
      // The technician moved on (typed, tapped another tyre, closed the wizard)
      // while the request was in flight - release this slot straight away.
      fetch('/technician/esp/disarm', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ token: data.token })
      }).catch(() => {});
      return;
    }
    espPendingCode = null;
    espListen = { token: data.token, code, timer: null, seq: 0 };
    espListen.timer = setInterval(pollEsp, 1000);
    setEspStatus(code, tyreReadings[code] ? 'received' : 'listening');
  } catch (err) {
    if (espPendingCode === code) {
      espPendingCode = null;
      setEspStatus(code, idleEspState(code));   // manual typing still works
    }
  }
}

async function pollEsp() {
  if (!espListen) return;
  const { token, code } = espListen;
  try {
    const res = await fetch(`/technician/esp/poll?token=${encodeURIComponent(token)}&after=${espListen.seq}`);
    const data = await res.json();
    if (!espListen || espListen.token !== token) return;   // superseded meanwhile
    if (data.status === 'received') {
      // Keep listening: a later message replaces this one.
      espListen.seq = data.seq;
      applyEspResult(code, data.values);
    } else if (data.status === 'expired') {
      stopEspListening(false);
      setEspStatus(code, idleEspState(code));
    }
  } catch (err) { /* transient network error - keep listening */ }
}

function stopEspListening(tellServer) {
  if (espPendingCode) {
    const pc = espPendingCode;
    espPendingCode = null;
    if (tellServer) setEspStatus(pc, idleEspState(pc));
  }
  if (!espListen) return;
  clearInterval(espListen.timer);
  const { token, code } = espListen;
  espListen = null;
  if (tellServer) {
    setEspStatus(code, idleEspState(code));
    fetch('/technician/esp/disarm', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ token })
    }).catch(() => {});
  }
}

function applyEspResult(code, values) {
  // Any number of readings; the LAST value is the average (at least one reading + the average).
  if (!Array.isArray(values) || values.length < 2) return;
  const avg = parseFloat(parseFloat(values[values.length - 1]).toFixed(2));
  if (!isFinite(avg)) return;
  const replaced = !!tyreReadings[code];
  tyreReadings[code] = values.map(Number);   // every value is kept and saved (replaces any older set)
  tyreValues[code] = avg;                    // only the average is shown
  const input = document.getElementById(`input-${code}`);
  if (input) input.value = avg.toFixed(2);
  setEspStatus(code, 'received');
  markFilledDots();
  showToast(`${replaced ? 'ESP32 reading updated' : 'ESP32 reading received'} ✔  (${avg.toFixed(2)} mm)`);
}

function highlightTyre(code) {
  document.querySelectorAll('.tyre-dot').forEach(d => d.classList.remove('active'));
  const dot = document.getElementById(`dot-${code}`);
  if (dot) dot.classList.add('active');
}

function markFilledDots() {
  Object.keys(tyreValues).forEach(code => {
    const dot = document.getElementById(`dot-${code}`);
    if (dot && tyreValues[code] !== '' && tyreValues[code] !== undefined) {
      dot.classList.add('filled');
    }
  });
}

/* ---------------------------- Camera capture ---------------------------- */
async function openCamera(mode) {
  activeCameraMode = mode;
  const overlay = document.getElementById('camera-overlay-rect');
  const caption = document.getElementById('camera-caption');
  overlay.className = 'camera-overlay-rect ' + (mode === 'plate' ? 'plate-shape' : 'odo-shape');
  caption.textContent = mode === 'plate'
    ? 'Align the license plate inside the box'
    : 'Align the odometer inside the box';

  document.getElementById('camera-modal').classList.add('open');

  try {
    mediaStream = await navigator.mediaDevices.getUserMedia({
      video: {
        facingMode: { ideal: 'environment' },
        width: { ideal: 1920 },
        height: { ideal: 1440 }
      },
      audio: false
    });
    const video = document.getElementById('camera-video');
    video.srcObject = mediaStream;
  } catch (err) {
    showToast('Could not access camera. Please check permissions.', true);
    closeCamera();
  }
}

function closeCamera() {
  document.getElementById('camera-modal').classList.remove('open');
  if (mediaStream) {
    mediaStream.getTracks().forEach(t => t.stop());
    mediaStream = null;
  }
}

function captureShot() {
  const video = document.getElementById('camera-video');
  const stage = document.querySelector('.camera-stage');
  const overlay = document.getElementById('camera-overlay-rect');

  const stageRect = stage.getBoundingClientRect();
  const overlayRect = overlay.getBoundingClientRect();

  const vw = video.videoWidth;
  const vh = video.videoHeight;
  if (!vw || !vh) {
    showToast('Camera not ready yet, please try again.', true);
    return;
  }

  // "object-fit: cover" scale factor between native video and rendered stage
  const scale = Math.max(stageRect.width / vw, stageRect.height / vh);
  const renderedW = vw * scale;
  const renderedH = vh * scale;
  const offsetX = (renderedW - stageRect.width) / 2;
  const offsetY = (renderedH - stageRect.height) / 2;

  const overlayLeft = overlayRect.left - stageRect.left;
  const overlayTop = overlayRect.top - stageRect.top;

  const srcX = (overlayLeft + offsetX) / scale;
  const srcY = (overlayTop + offsetY) / scale;
  const srcW = overlayRect.width / scale;
  const srcH = overlayRect.height / scale;

  const canvas = document.getElementById('capture-canvas');
  canvas.width = Math.round(srcW);
  canvas.height = Math.round(srcH);
  const ctx = canvas.getContext('2d');
  ctx.drawImage(video, srcX, srcY, srcW, srcH, 0, 0, canvas.width, canvas.height);

  const dataUrl = canvas.toDataURL('image/jpeg', 0.88);

  if (activeCameraMode === 'plate') {
    plateImageData = dataUrl;
    const preview = document.getElementById('plate-preview');
    preview.src = dataUrl;
    preview.style.display = 'block';
  } else {
    odometerImageData = dataUrl;
    const preview = document.getElementById('odometer-preview');
    preview.src = dataUrl;
    preview.style.display = 'block';
  }

  closeCamera();
}

/* ---------------------------- Submit / Edit / Delete ---------------------------- */
function validateBeforeSubmit() {
  if (!selectedType) {
    showToast('Please choose a vehicle type.', true);
    return false;
  }
  if (!plateImageData) {
    showToast('Please take a photo of the license plate.', true);
    return false;
  }
  if (!odometerImageData) {
    showToast('Please take a photo of the odometer.', true);
    return false;
  }
  const cfg = CFG[selectedType];
  for (const rowCfg of cfg.rows) {
    for (const t of [...rowCfg.left, ...rowCfg.right]) {
      const v = tyreValues[t.code];
      if (v === undefined || v === '' || isNaN(parseFloat(v))) {
        showToast(`Please enter the tread depth for ${t.label}.`, true);
        highlightTyre(t.code);
        document.getElementById(`input-${t.code}`).focus();
        return false;
      }
    }
  }
  return true;
}

/* Tyres of the vehicle being edited whose value was typed by hand (not received from the gauge). */
function manualTyres() {
  const out = [];
  if (!selectedType) return out;
  CFG[selectedType].rows.forEach(rowCfg => {
    [...rowCfg.left, ...rowCfg.right].forEach(t => {
      if (hasManualValue(t.code)) out.push({ code: t.code, label: t.label, value: tyreValues[t.code] });
    });
  });
  return out;
}

async function submitInspection() {
  stopEspListening(true);
  if (!validateBeforeSubmit()) return;

  // Some values typed by hand? Ask before saving.
  const manual = manualTyres();
  if (manual.length) { openManualConfirm(manual); return; }
  await saveInspection();
}

function openManualConfirm(list) {
  const box = document.getElementById('manual-confirm-list');
  box.innerHTML = '';
  list.forEach(t => {
    const chip = document.createElement('span');
    chip.className = 'manual-chip';
    chip.textContent = `${t.label}: ${parseFloat(t.value).toFixed(2)} mm`;
    box.appendChild(chip);
  });
  document.getElementById('manual-confirm-overlay').classList.add('open');
  const cancel = document.getElementById('manual-cancel-btn');
  if (cancel) cancel.focus();
}

function closeManualConfirm() {
  document.getElementById('manual-confirm-overlay').classList.remove('open');
}

async function confirmManualSubmit() {
  closeManualConfirm();
  await saveInspection();
}

document.addEventListener('keydown', e => {
  if (e.key === 'Escape') {
    const ov = document.getElementById('manual-confirm-overlay');
    if (ov && ov.classList.contains('open')) closeManualConfirm();
  }
});

async function saveInspection() {
  const cleanedTyres = {};
  Object.keys(tyreValues).forEach(code => {
    cleanedTyres[code] = parseFloat(parseFloat(tyreValues[code]).toFixed(2));
  });

  const payload = {
    id: editingId,
    vehicle_type: selectedType,
    plate_image: plateImageData,
    odometer_image: odometerImageData,
    route_type: routeType,
    tyres: cleanedTyres,
    tyre_readings: tyreReadings   // ESP32 tyres only: [r1..rN, avg]; server re-checks
  };

  const btn = document.getElementById('complete-btn');
  btn.disabled = true;
  btn.textContent = 'Saving...';

  try {
    const res = await fetch('/technician/save', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(payload)
    });
    const data = await res.json();
    if (!res.ok) throw new Error(data.error || 'Save failed');
    showToast(editingId ? 'Inspection updated ✔' : 'Inspection added ✔');
    closeWizard();
    setTimeout(() => window.location.reload(), 500);
  } catch (err) {
    showToast(err.message, true);
  } finally {
    btn.disabled = false;
    btn.textContent = '✓ Complete';
  }
}

async function editVehicle(id) {
  document.querySelectorAll('.card-menu-popover.open').forEach(el => el.classList.remove('open'));
  try {
    const res = await fetch(`/technician/vehicle/${id}`);
    const data = await res.json();
    if (!res.ok) throw new Error(data.error || 'Could not load record');

    resetWizardState();
    editingId = id;
    selectedType = data.vehicle_type;
    plateImageData = data.plate_image || null;
    odometerImageData = data.odometer_image || null;
    tyreValues = data.tyres || {};
    tyreReadings = data.tyre_readings || {};
    routeType = data.route_type === 'trunk' ? 'trunk' : 'feeder';

    document.getElementById('wizard-title').textContent = 'Edit Inspection';
    document.querySelectorAll('.type-card').forEach(c => {
      c.classList.toggle('selected', c.dataset.type === selectedType);
    });

    if (plateImageData) {
      const pp = document.getElementById('plate-preview');
      pp.src = plateImageData; pp.style.display = 'block';
    }
    if (odometerImageData) {
      const op = document.getElementById('odometer-preview');
      op.src = odometerImageData; op.style.display = 'block';
    }

    buildTyreUI(selectedType);
    updateRouteTypeUI();
    markFilledDots();
    showStep(2);
    document.getElementById('wizard-overlay').classList.add('open');
  } catch (err) {
    showToast(err.message, true);
  }
}

async function deleteVehicle(id) {
  document.querySelectorAll('.card-menu-popover.open').forEach(el => el.classList.remove('open'));
  if (!confirm('Delete this vehicle inspection? This cannot be undone.')) return;
  try {
    const res = await fetch(`/technician/delete/${id}`, { method: 'POST' });
    const data = await res.json();
    if (!res.ok) throw new Error(data.error || 'Delete failed');
    document.querySelector(`.vehicle-card[data-id="${id}"]`).remove();
    showToast('Inspection deleted');
    if (document.querySelectorAll('.vehicle-card').length === 0) {
      window.location.reload();
    }
  } catch (err) {
    showToast(err.message, true);
  }
}


/* ==========================================================================
   ESP32 device selector (home page) - chosen once, used for every vehicle
   ========================================================================== */
let currentDevice = (window.CURRENT_DEVICE || '');

function deviceLabel(id) {
  return (window.DEVICE_LABELS && window.DEVICE_LABELS[id]) || '';
}

function updateDeviceStatus() {
  const el = document.getElementById('device-status');
  const panel = document.getElementById('device-panel');
  const sel = document.getElementById('device-select');
  if (!el) return;
  if (sel && sel.value !== currentDevice) sel.value = currentDevice;
  if (currentDevice) {
    el.innerHTML = '<span class="dp-dot on"></span> Linked to <strong>' + deviceLabel(currentDevice) +
                   '</strong> <span class="dp-id">' + currentDevice + '</span>';
    if (panel) panel.classList.add('linked');
  } else {
    el.innerHTML = '<span class="dp-dot"></span> No device selected \u2014 pick one to measure with the ESP32 gauge';
    if (panel) panel.classList.remove('linked');
  }
}

async function setDevice(id, quiet) {
  try {
    const res = await fetch('/technician/device', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ device: id })
    });
    const data = await res.json();
    if (!res.ok) throw new Error(data.error || 'Could not save device');
    currentDevice = data.device || '';
    try {
      if (currentDevice) localStorage.setItem('smrt_device', currentDevice);
      else localStorage.removeItem('smrt_device');
    } catch (e) { /* storage unavailable - fine */ }
    updateDeviceStatus();
    if (!quiet) showToast(currentDevice ? `${deviceLabel(currentDevice)} selected \u2714` : 'Device cleared');
  } catch (err) {
    currentDevice = window.CURRENT_DEVICE || '';
    updateDeviceStatus();
    if (!quiet) showToast('Could not save the device. Try again.');
  }
}

function onDeviceChange(sel) {
  setDevice(sel.value, false);
}

document.addEventListener('DOMContentLoaded', () => {
  // New login: re-apply the device this technician used last time on this phone.
  if (!currentDevice) {
    let saved = '';
    try { saved = localStorage.getItem('smrt_device') || ''; } catch (e) {}
    if (saved && deviceLabel(saved)) { setDevice(saved, true); return; }
  }
  updateDeviceStatus();
});


/* ==========================================================================
   Gauge link light (home page device panel)
   The ESP32 gauges talk to the SERVER over MQTT; this light shows whether the
   server's connection to the broker is up - the same light as the Android app:
     green  "Server is running"   gold "Connecting..."   red "Server error" (tap to retry)
   ========================================================================== */
const ESP_LINK_TEXT = {
  connected: 'Server is running',
  connecting: 'Connecting\u2026',
  offline: 'Server error',
  disabled: 'Gauge link is switched off',
};
let espLinkState = 'connecting';

function setEspLink(state, detail) {
  espLinkState = state;
  const btn = document.getElementById('esp-link');
  const txt = document.getElementById('esp-link-text');
  if (!btn || !txt) return;
  btn.className = 'dp-link ' + state;
  btn.disabled = state !== 'offline';           // only the red light is tappable
  txt.textContent = ESP_LINK_TEXT[state] || ESP_LINK_TEXT.offline;
  if (state === 'offline') {
    const hint = document.createElement('span');
    hint.className = 'dp-link-hint';
    hint.textContent = ' \u00B7 tap to retry';
    txt.appendChild(hint);
  }
  btn.title = detail || (state === 'offline' ? 'Tap to try connecting again' : '');
}

async function refreshEspLink() {
  try {
    const res = await fetch('/technician/esp/status', { cache: 'no-store' });
    if (res.status === 401 || res.status === 403 || res.redirected) return;   // signed out: nothing to show
    const data = await res.json();
    setEspLink(data.link || 'offline', data.detail || data.last_message || '');
  } catch (err) {
    setEspLink('offline', "Can't reach the server");
  }
}

async function retryEspLink() {
  if (espLinkState !== 'offline') return;
  setEspLink('connecting', '');
  try {
    const res = await fetch('/technician/esp/reconnect', { method: 'POST' });
    const data = await res.json();
    setEspLink(data.link || 'connecting', data.detail || '');
  } catch (err) {
    setEspLink('offline', "Can't reach the server");
    return;
  }
  setTimeout(refreshEspLink, 1500);
  setTimeout(refreshEspLink, 4500);
}

document.addEventListener('DOMContentLoaded', () => {
  refreshEspLink();
  setInterval(refreshEspLink, 5000);
  // Coming back to the tab/phone: check the link straight away.
  document.addEventListener('visibilitychange', () => { if (!document.hidden) refreshEspLink(); });
});
