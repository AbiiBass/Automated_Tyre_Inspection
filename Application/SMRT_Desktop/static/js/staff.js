/* ==========================================================================
   SMRT Staff Dashboard Logic
   ========================================================================== */

function showToast(msg, isError) {
  const t = document.getElementById('toast');
  t.textContent = msg;
  t.classList.toggle('error', !!isError);
  t.classList.add('show');
  setTimeout(() => t.classList.remove('show'), 2800);
}

/* ---------------------------- Filters (multi-select) ---------------------------- */
const selectedTypes = new Set();
const selectedRoutes = new Set();   // holds at most ONE route: Feeder or Trunk, never both
let incompleteOnly = false;
let currentSort = 'last_edited';

function togglePill(kind, value) {
  if (kind === 'all') {
    selectedTypes.clear();
    selectedRoutes.clear();
    incompleteOnly = false;
  } else if (kind === 'type') {
    if (selectedTypes.has(value)) selectedTypes.delete(value);
    else selectedTypes.add(value);
  } else if (kind === 'route') {
    // Feeder and Trunk are mutually exclusive: tapping the active one turns
    // it off; tapping the other one switches to it. Never both.
    const wasActive = selectedRoutes.has(value);
    selectedRoutes.clear();
    if (!wasActive) selectedRoutes.add(value);
  } else if (kind === 'incomplete') {
    incompleteOnly = !incompleteOnly;
  }

  syncPillButtons();
  applyFilters();

  // Cars don't have a route type — warn (but still apply) if both are active.
  if (selectedTypes.has('car') && selectedRoutes.size > 0) {
    document.getElementById('filter-warning-overlay').classList.add('open');
  }
}

function closeFilterWarning() {
  document.getElementById('filter-warning-overlay').classList.remove('open');
}

function syncPillButtons() {
  const allBtn = document.querySelector('.filter-pill[data-pill="all"]');
  const noneSelected = selectedTypes.size === 0 && selectedRoutes.size === 0 && !incompleteOnly;
  if (allBtn) allBtn.classList.toggle('active', noneSelected);

  document.querySelectorAll('#type-pill-group .filter-pill[data-pill^="type:"]').forEach(btn => {
    const val = btn.dataset.pill.split(':')[1];
    btn.classList.toggle('active', selectedTypes.has(val));
  });
  document.querySelectorAll('#route-pill-group .filter-pill[data-pill^="route:"]').forEach(btn => {
    const val = btn.dataset.pill.split(':')[1];
    btn.classList.toggle('active', selectedRoutes.has(val));
  });
  const incBtn = document.getElementById('incomplete-pill');
  if (incBtn) incBtn.classList.toggle('active', incompleteOnly);
}

function updateIncompleteCount() {
  const el = document.getElementById('incomplete-count');
  if (!el) return;
  const n = document.querySelectorAll('.inspection-card[data-incomplete="1"]').length;
  el.textContent = `(${n})`;
}

function applyFilters() {
  const cards = document.querySelectorAll('.inspection-card');
  let visibleCount = 0;

  cards.forEach(card => {
    const type = card.dataset.type;
    const route = card.dataset.route;
    const typeMatch = selectedTypes.size === 0 || selectedTypes.has(type);
    const routeMatch = selectedRoutes.size === 0 || selectedRoutes.has(route);
    const incompleteMatch = !incompleteOnly || card.dataset.incomplete === '1';
    const match = typeMatch && routeMatch && incompleteMatch;
    card.style.display = match ? '' : 'none';
    if (match) visibleCount++;
  });

  const noMatches = document.getElementById('no-filter-matches');
  if (noMatches) noMatches.style.display = (cards.length > 0 && visibleCount === 0) ? 'block' : 'none';
}

/* ---------------------------- Sorting ---------------------------- */
function applySort(value) {
  currentSort = value;
  const grid = document.getElementById('staff-grid');
  if (!grid) return;
  const cards = Array.from(grid.querySelectorAll('.inspection-card'));

  cards.sort((a, b) => {
    if (value === 'plate' || value === 'plate_desc') {
      const pa = a.dataset.plate || '';
      const pb = b.dataset.plate || '';
      // Vehicles with no plate text yet always sort to the end, regardless
      // of A-Z vs Z-A direction, so blanks don't jump around confusingly.
      if (pa && !pb) return -1;
      if (!pa && pb) return 1;
      const cmp = pa.localeCompare(pb);
      return value === 'plate' ? cmp : -cmp;
    }
    // last_edited / last_edited_oldest
    const cmp = (a.dataset.lastEdited || '').localeCompare(b.dataset.lastEdited || '');
    return value === 'last_edited_oldest' ? cmp : -cmp;
  });

  cards.forEach(card => grid.appendChild(card));
}

/* ---------------------------- Card expand/collapse ---------------------------- */
function toggleCard(id) {
  const card = document.querySelector(`.inspection-card[data-id="${id}"]`);
  if (!card) return;
  const expanded = card.classList.toggle('expanded');
  const header = card.querySelector('.ic-header');
  header.setAttribute('aria-expanded', expanded ? 'true' : 'false');
  syncExpandAllButton();
}

function toggleExpandAll() {
  const cards = document.querySelectorAll('.inspection-card');
  if (cards.length === 0) return;
  const anyCollapsed = Array.from(cards).some(c => !c.classList.contains('expanded'));
  cards.forEach(card => {
    card.classList.toggle('expanded', anyCollapsed);
    card.querySelector('.ic-header').setAttribute('aria-expanded', anyCollapsed ? 'true' : 'false');
  });
  syncExpandAllButton();
}

function syncExpandAllButton() {
  const cards = document.querySelectorAll('.inspection-card');
  const icon = document.getElementById('expand-toggle-icon');
  const label = document.getElementById('expand-toggle-label');
  if (!icon || !label || cards.length === 0) return;
  const allExpanded = Array.from(cards).every(c => c.classList.contains('expanded'));
  icon.className = allExpanded ? 'fa fa-compress' : 'fa fa-expand';
  label.textContent = allExpanded ? 'Collapse All' : 'Expand All';
}

/* ---------------------------- Inline text + route type editing ---------------------------- */
/* ---------------------------- Ask AI to read the plate photo ---------------------------- */
async function askAIForSingle(task, id, btnEl) {
  if (window.ocrBatchRunning) {
    showToast('A bulk "Convert All" job is running — please wait for it to finish.', true);
    return;
  }

  const cfg = task === 'plate'
    ? { endpoint: 'ocr_plate', inputClass: '.plate-text-input', field: 'plate_text', resultKey: 'plate', label: 'plate' }
    : { endpoint: 'ocr_odometer', inputClass: '.odometer-text-input', field: 'odometer_text', resultKey: 'reading', label: 'odometer' };

  const card = btnEl.closest('.inspection-card');
  const input = card ? card.querySelector(cfg.inputClass) : null;
  if (!input) return;

  const originalHtml = btnEl.innerHTML;
  btnEl.disabled = true;
  btnEl.innerHTML = '<i class="fa fa-spinner fa-spin" aria-hidden="true"></i> Reading...';

  try {
    const res = await fetch(`/staff/${cfg.endpoint}/${id}`, { method: 'POST' });
    const data = await res.json();
    if (!res.ok) throw new Error(data.error || `Could not read the ${cfg.label} photo.`);
    const value = data[cfg.resultKey];
    if (!value) throw new Error(data.error || `AI couldn't read this ${cfg.label} photo.`);

    input.value = value;
    await saveText(id, cfg.field, input);
    showToast('AI reading applied — please double-check it against the photo.');
  } catch (err) {
    showToast(err.message, true);
  } finally {
    btnEl.disabled = false;
    btnEl.innerHTML = originalHtml;
  }
}

async function askAIForPlate(id, btnEl) {
  return askAIForSingle('plate', id, btnEl);
}

async function askAIForOdometer(id, btnEl) {
  return askAIForSingle('odometer', id, btnEl);
}

async function saveText(id, field, inputEl) {
  const value = inputEl.value.trim();
  try {
    const res = await fetch(`/staff/update_text/${id}`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ [field]: value })
    });
    if (!res.ok) throw new Error('Could not save');

    inputEl.classList.toggle('needs-fill', value === '');

    const hintId = field === 'plate_text' ? `hint-plate-${id}` : `hint-odo-${id}`;
    const hint = document.getElementById(hintId);
    if (hint) {
      hint.textContent = value ? 'Saved ✓' : '';
      if (value) setTimeout(() => { hint.textContent = ''; }, 1800);
    }

    // Reflect the change in the collapsed header immediately.
    const card = inputEl.closest('.inspection-card');
    if (card) {
      const liveSpan = card.querySelector(`.ic-header [data-live="${field}"]`);
      if (liveSpan) {
        if (field === 'odometer_text') {
          liveSpan.textContent = value ? `${value} km` : '—';
        } else {
          liveSpan.textContent = value || '—';
        }
      }
      if (field === 'plate_text') {
        card.dataset.plate = value.toLowerCase();
        if (currentSort === 'plate' || currentSort === 'plate_desc') applySort(currentSort);
      }
      updateCardCompletionState(card);
    }
  } catch (err) {
    showToast('Could not save text. Please try again.', true);
  }
}

function updateCardCompletionState(card) {
  const plateInput = card.querySelector('.plate-text-input');
  const odoInput = card.querySelector('.odometer-text-input');
  const plateVal = plateInput ? plateInput.value.trim() : '';
  const odoVal = odoInput ? odoInput.value.trim() : '';
  const isComplete = !!plateVal && !!odoVal;
  card.classList.toggle('complete', isComplete);
  card.dataset.incomplete = isComplete ? '0' : '1';
  // The Incomplete filter is NOT re-applied here on purpose: a card you've
  // just finished stays on screen (so it doesn't vanish mid-edit) and drops
  // out the next time any filter is changed. The pill count updates live.
  updateIncompleteCount();
}

async function onStaffRouteSliderChange(id, checkboxEl) {
  const routeType = checkboxEl.checked ? 'trunk' : 'feeder';
  await saveRouteType(id, routeType, checkboxEl);
}

async function saveRouteType(id, routeType, sourceEl) {
  try {
    const res = await fetch(`/staff/update_text/${id}`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ route_type: routeType })
    });
    const data = await res.json();
    if (!res.ok) throw new Error(data.error || 'Could not save route type');

    const card = sourceEl.closest('.inspection-card');
    if (card) {
      const wrap = card.querySelector('.route-edit-control');
      if (wrap) {
        wrap.querySelector('.route-slider-label-feeder').classList.toggle('active', routeType === 'feeder');
        wrap.querySelector('.route-slider-label-trunk').classList.toggle('active', routeType === 'trunk');
        const checkbox = wrap.querySelector('input[type="checkbox"]');
        if (checkbox) checkbox.checked = (routeType === 'trunk');
      }
      card.dataset.route = routeType;

      const badge = card.querySelector('[data-route-badge]');
      if (badge) {
        badge.textContent = routeType === 'trunk' ? 'Trunk' : 'Feeder';
        badge.classList.remove('route-badge-feeder', 'route-badge-trunk');
        badge.classList.add(`route-badge-${routeType}`);
      }
      applyFilters();
    }

    const hint = document.getElementById(`hint-route-${id}`);
    if (hint) {
      hint.textContent = 'Saved ✓';
      setTimeout(() => { hint.textContent = ''; }, 1800);
    }
  } catch (err) {
    // Revert the switch to its previous position on failure.
    if (sourceEl && sourceEl.type === 'checkbox') sourceEl.checked = !sourceEl.checked;
    showToast(err.message || 'Could not save route type.', true);
  }
}

/* ---------------------------- Convert All Plates (bulk AI) ---------------------------- */
window.ocrBatchRunning = false;
let convertAllPollTimer = null;
let convertAllAppliedIds = new Set();
let convertAllTask = 'plate';

const CONVERT_ALL_CFG = {
  plate: {
    label: 'plate number', article: 'a', photoLabel: 'plate photo', imgClass: '.plate-img',
    inputClass: '.plate-text-input', title: 'Convert All Plates with AI',
    progressTitle: 'Converting Plates…', buttonId: 'convert-all-plate-btn',
    buttonLabel: 'Convert All Plates', toastNoun: 'plate',
  },
  odometer: {
    label: 'odometer reading', article: 'an', photoLabel: 'odometer photo', imgClass: '.odo-img',
    inputClass: '.odometer-text-input', title: 'Convert All Odometers with AI',
    progressTitle: 'Converting Odometers…', buttonId: 'convert-all-odometer-btn',
    buttonLabel: 'Convert All Odometers', toastNoun: 'odometer reading',
  },
};

function getVisibleCardIds() {
  return Array.from(document.querySelectorAll('.inspection-card'))
    .filter(c => c.style.display !== 'none')
    .map(c => c.dataset.id);
}

function getConvertAllCandidateIds(task) {
  // Mirrors the server's own eligibility rule (has the relevant photo, no
  // text yet) just so the confirmation dialog can show an honest count —
  // the server re-checks this itself regardless.
  const cfg = CONVERT_ALL_CFG[task];
  return Array.from(document.querySelectorAll('.inspection-card'))
    .filter(c => c.style.display !== 'none')
    .filter(c => {
      const img = c.querySelector(cfg.imgClass);
      const input = c.querySelector(cfg.inputClass);
      return img && input && !input.value.trim();
    })
    .map(c => c.dataset.id);
}

function openConvertAllWarning(task) {
  if (window.ocrBatchRunning) {
    showToast('A conversion is already running.', true);
    return;
  }
  convertAllTask = task;
  const cfg = CONVERT_ALL_CFG[task];
  const candidateCount = getConvertAllCandidateIds(task).length;

  document.getElementById('convert-all-warning-title').innerHTML =
    `<i class="fa fa-magic" aria-hidden="true"></i> ${cfg.title}`;

  const scopeText = document.getElementById('convert-all-scope-text');
  if (candidateCount === 0) {
    scopeText.innerHTML = `Every vehicle currently shown already has ${cfg.article} ${cfg.label} ` +
      `entered (or has no ${cfg.photoLabel}) — there's nothing to convert right now.`;
  } else {
    scopeText.innerHTML = `This will use AI to read the ${cfg.photoLabel} for <strong>${candidateCount} ` +
      `vehicle${candidateCount === 1 ? '' : 's'}</strong> currently shown that ${candidateCount === 1 ? "doesn't" : "don't"} ` +
      `already have ${cfg.article} ${cfg.label} typed in.`;
  }
  document.getElementById('convert-all-warning-overlay').classList.add('open');
}

function closeConvertAllWarning() {
  document.getElementById('convert-all-warning-overlay').classList.remove('open');
}

async function startConvertAll() {
  const task = convertAllTask;
  const ids = getVisibleCardIds();
  closeConvertAllWarning();

  if (ids.length === 0) {
    showToast('No vehicles to convert.', true);
    return;
  }

  window.ocrBatchRunning = true;
  convertAllAppliedIds = new Set();
  setConvertAllButtonBusy(task, true);
  showConvertAllProgress(task);
  updateConvertAllProgressUI({ processed: 0, total: ids.length, done: false });

  try {
    const res = await fetch('/staff/ocr_all/start', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ vehicle_ids: ids, task })
    });
    const data = await res.json();
    if (!res.ok) {
      window.ocrBatchRunning = false;
      setConvertAllButtonBusy(task, false);
      hideConvertAllProgress();
      showToast(data.error || 'Could not start conversion.', true);
      return;
    }
    pollConvertAllStatus(data.job_id, task);
  } catch (err) {
    window.ocrBatchRunning = false;
    setConvertAllButtonBusy(task, false);
    hideConvertAllProgress();
    showToast('Could not start conversion. Please try again.', true);
  }
}

function pollConvertAllStatus(jobId, task) {
  clearTimeout(convertAllPollTimer);

  const poll = async () => {
    try {
      const res = await fetch(`/staff/ocr_all/status/${jobId}`);
      const data = await res.json();
      if (!res.ok) {
        finishConvertAll(task, { error: data.error || 'Lost track of the conversion job.' });
        return;
      }

      updateConvertAllProgressUI(data);

      // Apply every result we haven't already applied to the DOM yet —
      // the batch job already persisted these server-side, so this is a
      // display-only update, not another save.
      data.results.forEach(r => {
        if (convertAllAppliedIds.has(r.id)) return;
        convertAllAppliedIds.add(r.id);
        if (r.value) applyOcrResultToCard(task, r.id, r.value);
      });

      if (data.done) {
        finishConvertAll(task, data);
      } else {
        convertAllPollTimer = setTimeout(poll, 900);
      }
    } catch (err) {
      convertAllPollTimer = setTimeout(poll, 1500);
    }
  };

  poll();
}

function finishConvertAll(task, data) {
  window.ocrBatchRunning = false;
  setConvertAllButtonBusy(task, false);
  const cfg = CONVERT_ALL_CFG[task];

  const summary = document.getElementById('convert-progress-summary');
  const hideBtn = document.getElementById('convert-progress-hide-btn');
  const doneBtn = document.getElementById('convert-progress-done-btn');

  if (data.error || data.fatal_error) {
    summary.innerHTML = `<span class="fail-count">${data.error || data.fatal_error}</span>`;
    showToast(data.error || data.fatal_error, true);
  } else {
    const results = data.results || [];
    const okCount = results.filter(r => r.value).length;
    const failCount = results.filter(r => r.error).length;
    summary.innerHTML =
      `<span class="ok-count">${okCount} converted</span>` +
      (failCount ? ` · <span class="fail-count">${failCount} couldn't be read</span>` : '');
    showToast(`AI ${cfg.toastNoun} conversion finished — ${okCount} converted. Please double-check the results.`);
  }

  hideBtn.style.display = 'none';
  doneBtn.style.display = 'inline-flex';
}

function setConvertAllButtonBusy(task, isBusy) {
  const cfg = CONVERT_ALL_CFG[task];
  const btn = document.getElementById(cfg.buttonId);
  if (!btn) return;
  btn.disabled = isBusy;
  btn.innerHTML = isBusy
    ? '<i class="fa fa-spinner fa-spin" aria-hidden="true"></i> Converting…'
    : `<i class="fa fa-magic" aria-hidden="true"></i> ${cfg.buttonLabel}`;
}

function showConvertAllProgress(task) {
  document.getElementById('convert-progress-title').innerHTML =
    `<i class="fa fa-magic" aria-hidden="true"></i> ${CONVERT_ALL_CFG[task].progressTitle}`;
  document.getElementById('convert-progress-hide-btn').style.display = 'inline-flex';
  document.getElementById('convert-progress-done-btn').style.display = 'none';
  document.getElementById('convert-progress-summary').innerHTML = '';
  document.getElementById('convert-all-progress-overlay').classList.add('open');
}

function hideConvertAllProgress() {
  // Only hides the modal - polling (if a job is still running) keeps going
  // in the background regardless, via the standing setTimeout chain.
  document.getElementById('convert-all-progress-overlay').classList.remove('open');
}

function updateConvertAllProgressUI(data) {
  const { processed, total } = data;
  const pct = total > 0 ? Math.round((processed / total) * 100) : 0;
  document.getElementById('convert-progress-bar-fill').style.width = pct + '%';
  document.getElementById('convert-progress-label').textContent =
    data.done ? `Finished — ${processed} of ${total}` : `Processing ${processed} of ${total}…`;
}

function applyOcrResultToCard(task, id, value) {
  const card = document.querySelector(`.inspection-card[data-id="${id}"]`);
  if (!card) return;
  const cfg = CONVERT_ALL_CFG[task];
  const input = card.querySelector(cfg.inputClass);
  if (input) {
    input.value = value;
    input.classList.remove('needs-fill');
  }

  if (task === 'plate') {
    card.dataset.plate = value.toLowerCase();
  }

  const liveSpan = card.querySelector(`.ic-header [data-live="${task === 'plate' ? 'plate_text' : 'odometer_text'}"]`);
  if (liveSpan) liveSpan.textContent = value ? (task === 'odometer' ? `${value} km` : value) : '—';

  const hint = document.getElementById(task === 'plate' ? `hint-plate-${id}` : `hint-odo-${id}`);
  if (hint) {
    hint.textContent = 'AI filled this in ✓';
    setTimeout(() => { hint.textContent = ''; }, 2500);
  }

  if (task === 'plate' && (currentSort === 'plate' || currentSort === 'plate_desc')) applySort(currentSort);
  updateCardCompletionState(card);
}

/* ---------------------------- Download spreadsheet ---------------------------- */
async function downloadSheet() {
  const dateFilter = window.CURRENT_DATE_FILTER || 'all';
  const params = new URLSearchParams();
  params.set('date_filter', dateFilter);
  params.set('sort', currentSort);
  if (selectedTypes.size > 0) params.set('types', Array.from(selectedTypes).join(','));
  if (selectedRoutes.size > 0) params.set('routes', Array.from(selectedRoutes).join(','));
  if (incompleteOnly) params.set('incomplete', '1');
  if (dateFilter === 'range') {
    const startInput = document.getElementById('range-start-input');
    const endInput = document.getElementById('range-end-input');
    if (startInput && startInput.value) params.set('start', startInput.value);
    if (endInput && endInput.value) params.set('end', endInput.value);
  }
  // No vehicle-type filter active -> hand back one workbook per type
  // (car/bus/double decker), bundled as a .zip, instead of one mixed file.
  if (selectedTypes.size === 0) params.set('split', '1');

  try {
    const res = await fetch(`/staff/download?${params.toString()}`);
    if (!res.ok) {
      const data = await res.json();
      document.querySelectorAll('.plate-text-input, .odometer-text-input').forEach(inp => {
        if (!inp.value.trim()) {
          inp.classList.add('needs-fill');
          const card = inp.closest('.inspection-card');
          if (card && !card.classList.contains('expanded')) {
            card.classList.add('expanded');
            card.querySelector('.ic-header').setAttribute('aria-expanded', 'true');
          }
        }
      });
      syncExpandAllButton();
      showToast(data.error || 'Please fill in all text fields before downloading.', true);
      return;
    }
    const blob = await res.blob();
    const disposition = res.headers.get('Content-Disposition') || '';
    let filename = 'vehicle_inspections.xlsx';
    const match = disposition.match(/filename="?([^"]+)"?/);
    if (match) filename = match[1];

    const url = window.URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = filename;
    document.body.appendChild(a);
    a.click();
    a.remove();
    window.URL.revokeObjectURL(url);
    showToast('Spreadsheet downloaded ✔');
  } catch (err) {
    showToast('Download failed. Please try again.', true);
  }
}

/* ---------------------------- Clear All Data (danger zone) ---------------------------- */
function openClearAllWarning() {
  const count = getVisibleCardIds().length;
  const scopeText = document.getElementById('clear-all-scope-text');
  if (count === 0) {
    scopeText.innerHTML = 'There is nothing currently shown on the dashboard to clear — ' +
      'adjust your filters above if you expected to see vehicles here.';
  } else {
    scopeText.innerHTML = `This will <strong>permanently delete the ${count} vehicle` +
      `${count === 1 ? '' : 's'} currently shown</strong> on the dashboard — every photo, ` +
      `tyre reading, and plate/odometer entry for them — based on whatever date, route, and ` +
      `vehicle type filters are active right now. Anything filtered out and not shown is left alone. ` +
      `They will also disappear from Fleet Overview.`;
  }
  document.getElementById('clear-warning-overlay').classList.add('open');
}

function closeClearAllWarning() {
  document.getElementById('clear-warning-overlay').classList.remove('open');
}

function proceedToPasswordConfirm() {
  closeClearAllWarning();
  const pwInput = document.getElementById('clear-password-input');
  pwInput.value = '';
  pwInput.type = 'password';
  document.getElementById('clear-password-toggle-icon').className = 'fa fa-eye';
  document.getElementById('clear-password-error').style.display = 'none';
  document.getElementById('clear-password-overlay').classList.add('open');
  setTimeout(() => pwInput.focus(), 100);
}

function closeClearPasswordModal() {
  document.getElementById('clear-password-overlay').classList.remove('open');
}

function toggleClearPasswordVisibility() {
  const pwInput = document.getElementById('clear-password-input');
  const icon = document.getElementById('clear-password-toggle-icon');
  const isHidden = pwInput.type === 'password';
  pwInput.type = isHidden ? 'text' : 'password';
  icon.classList.toggle('fa-eye', !isHidden);
  icon.classList.toggle('fa-eye-slash', isHidden);
}

async function confirmClearAll() {
  const pwInput = document.getElementById('clear-password-input');
  const password = pwInput.value;
  const errorBox = document.getElementById('clear-password-error');
  const errorText = document.getElementById('clear-password-error-text');
  const confirmBtn = document.getElementById('clear-confirm-btn');

  if (!password) {
    errorText.textContent = 'Please enter your password.';
    errorBox.style.display = 'flex';
    return;
  }

  confirmBtn.disabled = true;
  confirmBtn.innerHTML = '<i class="fa fa-spinner fa-spin" aria-hidden="true"></i> Deleting...';

  const dateFilter = window.CURRENT_DATE_FILTER || 'all';
  const payload = { password, date_filter: dateFilter };
  if (selectedTypes.size > 0) payload.types = Array.from(selectedTypes).join(',');
  if (selectedRoutes.size > 0) payload.routes = Array.from(selectedRoutes).join(',');
  if (incompleteOnly) payload.incomplete = true;
  if (dateFilter === 'range') {
    const startInput = document.getElementById('range-start-input');
    const endInput = document.getElementById('range-end-input');
    if (startInput && startInput.value) payload.start = startInput.value;
    if (endInput && endInput.value) payload.end = endInput.value;
  }

  try {
    const res = await fetch('/staff/clear_all', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(payload)
    });
    const data = await res.json();
    if (!res.ok) {
      errorText.textContent = data.error || 'Incorrect password. Please try again.';
      errorBox.style.display = 'flex';
      confirmBtn.disabled = false;
      confirmBtn.innerHTML = '<i class="fa fa-trash" aria-hidden="true"></i> Permanently Delete';
      return;
    }
    const count = data.deleted || 0;
    showToast(`${count} vehicle${count === 1 ? '' : 's'} deleted.`);
    closeClearPasswordModal();
    setTimeout(() => window.location.reload(), 500);
  } catch (err) {
    errorText.textContent = 'Something went wrong. Please try again.';
    errorBox.style.display = 'flex';
    confirmBtn.disabled = false;
    confirmBtn.innerHTML = '<i class="fa fa-trash" aria-hidden="true"></i> Permanently Delete';
  }
}

/* ---------------------------- Scroll to top ---------------------------- */
function scrollToTop() {
  window.scrollTo({ top: 0, behavior: 'smooth' });
}

function updateScrollTopButtonVisibility() {
  const btn = document.getElementById('scroll-top-btn');
  if (!btn) return;
  btn.classList.toggle('show', window.scrollY > 300);
}

window.addEventListener('scroll', updateScrollTopButtonVisibility, { passive: true });

/* ---------------------------- Date range picker ---------------------------- */
function toggleDateRangePopover(evt) {
  evt.stopPropagation();
  document.getElementById('date-range-popover').classList.toggle('open');
}

function closeDateRangePopover() {
  document.getElementById('date-range-popover').classList.remove('open');
}

document.addEventListener('click', (evt) => {
  const popover = document.getElementById('date-range-popover');
  const wrap = document.querySelector('.date-range-wrap');
  if (popover && popover.classList.contains('open') && wrap && !wrap.contains(evt.target)) {
    popover.classList.remove('open');
  }
});

function applyDateRange() {
  const start = document.getElementById('range-start-input').value;
  const end = document.getElementById('range-end-input').value;
  if (!start || !end) {
    showToast('Please choose both a start and an end date.', true);
    return;
  }
  const url = new URL(window.location.href);
  url.searchParams.set('date_filter', 'range');
  url.searchParams.set('start', start);
  url.searchParams.set('end', end);
  window.location.href = url.toString();
}

/* ---------------------------- Right-click context menu ---------------------------- */
let cardContextMenuTargetId = null;

function showCardContextMenu(evt, id) {
  evt.preventDefault();
  evt.stopPropagation();
  cardContextMenuTargetId = id;
  const menu = document.getElementById('card-context-menu');
  const vw = window.innerWidth;
  const vh = window.innerHeight;
  // Keep the menu on-screen even if the right-click happens near an edge.
  const left = Math.min(evt.clientX, vw - 180);
  const top = Math.min(evt.clientY, vh - 60);
  menu.style.left = left + 'px';
  menu.style.top = top + 'px';
  menu.classList.add('open');
}

function hideCardContextMenu() {
  document.getElementById('card-context-menu').classList.remove('open');
  cardContextMenuTargetId = null;
}

document.addEventListener('click', hideCardContextMenu);
document.addEventListener('scroll', hideCardContextMenu, true);

/* ---------------------------- Selection mode (checkboxes hidden until needed) ---------------------------- */
function enableSelectionMode(id) {
  hideCardContextMenu();
  const staffPage = document.querySelector('.staff-page');
  if (staffPage) staffPage.classList.add('selection-mode');
  document.getElementById('cancel-selection-btn').style.display = 'inline-flex';

  // Right-clicking a specific card and choosing "To Delete" pre-selects
  // that card, saving the person an extra click.
  if (id) {
    const card = document.querySelector(`.inspection-card[data-id="${id}"]`);
    const checkbox = card ? card.querySelector('.card-select-checkbox') : null;
    if (checkbox) {
      checkbox.checked = true;
      toggleCardSelection(id, checkbox);
    }
  }
}

function disableSelectionMode() {
  const staffPage = document.querySelector('.staff-page');
  if (staffPage) staffPage.classList.remove('selection-mode');
  document.getElementById('cancel-selection-btn').style.display = 'none';
  document.getElementById('delete-selected-btn').style.display = 'none';
  document.getElementById('selected-count').textContent = '0';
  selectedCardIds.clear();
  document.querySelectorAll('.card-select-checkbox').forEach(cb => { cb.checked = false; });
}

/* ---------------------------- Select + delete specific rows ---------------------------- */
const selectedCardIds = new Set();

function toggleCardSelection(id, checkboxEl) {
  if (checkboxEl.checked) {
    selectedCardIds.add(id);
  } else {
    selectedCardIds.delete(id);
  }
  const btn = document.getElementById('delete-selected-btn');
  const countEl = document.getElementById('selected-count');
  countEl.textContent = selectedCardIds.size;
  btn.style.display = selectedCardIds.size > 0 ? 'inline-flex' : 'none';
}

function openDeleteSelectedWarning() {
  if (selectedCardIds.size === 0) return;
  document.getElementById('delete-selected-text').innerHTML =
    `Delete the <strong>${selectedCardIds.size}</strong> selected vehicle${selectedCardIds.size === 1 ? '' : 's'}? ` +
    `They will also disappear from Fleet Overview. This cannot be undone.`;
  document.getElementById('delete-selected-overlay').classList.add('open');
}

function closeDeleteSelectedWarning() {
  document.getElementById('delete-selected-overlay').classList.remove('open');
}

async function confirmDeleteSelected() {
  const btn = document.getElementById('delete-selected-confirm-btn');
  const originalHtml = btn.innerHTML;
  btn.disabled = true;
  btn.innerHTML = '<i class="fa fa-spinner fa-spin" aria-hidden="true"></i> Deleting...';

  try {
    const res = await fetch('/staff/delete_selected', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ ids: Array.from(selectedCardIds) })
    });
    const data = await res.json();
    if (!res.ok) throw new Error(data.error || 'Could not delete the selected vehicles.');

    showToast(`${data.deleted} vehicle${data.deleted === 1 ? '' : 's'} deleted.`);
    closeDeleteSelectedWarning();
    setTimeout(() => window.location.reload(), 400);
  } catch (err) {
    showToast(err.message, true);
    btn.disabled = false;
    btn.innerHTML = originalHtml;
  }
}

document.addEventListener('DOMContentLoaded', () => {
  // Arriving from Fleet Overview's "Fill in on Dashboard" button.
  if (window.START_INCOMPLETE) incompleteOnly = true;
  syncPillButtons();
  applyFilters();
  syncExpandAllButton();
  document.querySelectorAll('.inspection-card').forEach(updateCardCompletionState);
  updateScrollTopButtonVisibility();
});


/* ==========================================================================
   Tyre range bars (ESP32 readings)
   An ESP32 tyre carries [r1, r2, ... rN, average]: ANY number of readings,
   and the LAST value is always the average.

   - The line runs from the LOWEST reading to the HIGHEST reading: both ends
     of the line are checkpoints, nothing extends beyond them.
   - Readings with the same value share ONE checkpoint (a small "x2" badge
     says how many), and its label lists which readings they are.
   - If all the readings are identical there is just one checkpoint and no line.
   - The average is the red diamond above the line, so it can never cover a
     checkpoint, and every individual reading is also listed as a chip under
     the bar. Hover a chip to light up its checkpoint, click to read it out.
   ========================================================================== */
(function () {
  function fmt(n) { return Number(n).toFixed(2); }

  function listNames(idx) {                 // [0,2,3] -> "Readings 1, 3 and 4"
    const n = idx.map(i => i + 1);
    if (n.length === 1) return 'Reading ' + n[0];
    return 'Readings ' + n.slice(0, -1).join(', ') + ' and ' + n[n.length - 1];
  }

  function groupReadings(reads) {           // same value (to 2 dp) -> same checkpoint
    const groups = [];
    reads.forEach((v, i) => {
      const key = fmt(v);
      let g = groups.find(x => x.key === key);
      if (!g) { g = { key, value: v, idx: [] }; groups.push(g); }
      g.idx.push(i);
    });
    return groups;
  }

  // Exposed so the tutorial can draw the very same bar as a demo.
  window.buildRangeBarHtml = function (values, label) {
    const lbl = label || 'Tyre';
    const nums = values.map(Number);
    const avg = nums[nums.length - 1];        // the LAST value is always the average
    const reads = nums.slice(0, -1);          // everything before it is a reading (any number)
    if (!reads.length) return '';
    const groups = groupReadings(reads);
    const lo = Math.min(...groups.map(g => g.value));
    const hi = Math.max(...groups.map(g => g.value));
    const span = hi - lo;
    const pct = v => (span > 0 ? ((v - lo) / span) * 100 : 50);
    const avgPct = Math.min(100, Math.max(0, pct(avg)));

    let stage = '';
    if (span > 0) stage += '<div class="rb-range"></div>';
    stage += `<div class="rb-avg-stem" style="left:${avgPct.toFixed(2)}%"></div>`;
    stage += `<button type="button" class="rb-point rb-avg" style="left:${avgPct.toFixed(2)}%"` +
             ` data-tip="${lbl} · Average: ${fmt(avg)} mm" aria-label="Average: ${fmt(avg)} mm"></button>`;
    groups.forEach(g => {
      const name = listNames(g.idx);
      stage += `<button type="button" class="rb-point" style="left:${pct(g.value).toFixed(2)}%"` +
               ` data-idx="${g.idx.join(' ')}" data-tip="${lbl} · ${name}: ${fmt(g.value)} mm"` +
               ` aria-label="${name}: ${fmt(g.value)} mm">` +
               (g.idx.length > 1 ? `<span class="rb-count">×${g.idx.length}</span>` : '') +
               '</button>';
    });
    if (span > 0) {
      stage += `<span class="rb-end" style="left:0">${fmt(lo)}</span><span class="rb-end" style="left:100%">${fmt(hi)}</span>`;
    } else {
      stage += `<span class="rb-end" style="left:50%">${fmt(lo)}</span>`;
    }

    const chips = reads.map((v, i) =>
      `<button type="button" class="rb-chip" data-idx="${i}">R${i + 1} <b>${fmt(v)}</b></button>`
    ).join('');

    return `<div class="rb-stage">${stage}</div><div class="rb-chips">${chips}</div>`;
  };

  function initRangeBars(root) {
    (root || document).querySelectorAll('.range-bar:not([data-ready])').forEach(el => {
      let values;
      try { values = JSON.parse(el.getAttribute('data-readings')); } catch (e) { return; }
      // [r1..rN, avg]: any number of readings, but at least one plus the average.
      if (!Array.isArray(values) || values.length < 2 || !values.every(v => isFinite(Number(v)))) return;
      el.innerHTML = window.buildRangeBarHtml(values, el.getAttribute('data-label'));
      el.setAttribute('data-ready', '1');
    });
  }

  /* ---- floating label (one shared element) ---- */
  let tipEl = null, tipFor = null;
  function hideTip() {
    if (tipEl) tipEl.classList.remove('show');
    if (tipFor) tipFor.classList.remove('selected');
    tipFor = null;
  }
  function showTip(point) {
    if (!tipEl) {
      tipEl = document.createElement('div');
      tipEl.className = 'rb-tip';
      tipEl.setAttribute('role', 'status');
      document.body.appendChild(tipEl);
    }
    if (tipFor) tipFor.classList.remove('selected');
    tipFor = point;
    point.classList.add('selected');
    tipEl.textContent = point.getAttribute('data-tip');
    tipEl.classList.toggle('is-avg', point.classList.contains('rb-avg'));
    tipEl.classList.add('show');
    const r = point.getBoundingClientRect();
    const w = tipEl.offsetWidth, h = tipEl.offsetHeight;
    let left = r.left + r.width / 2 - w / 2;
    left = Math.max(8, Math.min(left, window.innerWidth - w - 8));
    let top = r.top - h - 10;
    if (top < 8) top = r.bottom + 10;       // flip below if there's no room above
    tipEl.style.left = left + 'px';
    tipEl.style.top = top + 'px';
  }

  function pointsForChip(chip) {
    const bar = chip.closest('.range-bar');
    return bar ? bar.querySelector(`.rb-point[data-idx~="${chip.getAttribute('data-idx')}"]`) : null;
  }

  document.addEventListener('click', function (e) {
    const t = e.target.closest ? e.target : null;
    const pt = t && t.closest('.rb-point');
    const chip = t && t.closest('.rb-chip');
    const target = pt || (chip && pointsForChip(chip));
    if (target) {
      e.stopPropagation();
      if (tipFor === target) hideTip(); else showTip(target);
      return;
    }
    hideTip();
  }, true);
  document.addEventListener('keydown', e => { if (e.key === 'Escape') hideTip(); });
  window.addEventListener('scroll', hideTip, true);
  window.addEventListener('resize', hideTip);

  /* ---- hover: light up the chip(s) and checkpoint that belong together ---- */
  function setHighlight(el, on) {
    const bar = el.closest && el.closest('.range-bar');
    if (!bar) return;
    bar.querySelectorAll('.hl').forEach(x => x.classList.remove('hl'));
    if (!on) return;
    const raw = el.getAttribute('data-idx');
    if (!raw) return;
    const wanted = raw.split(' ');
    bar.querySelectorAll('[data-idx]').forEach(x => {
      const mine = x.getAttribute('data-idx').split(' ');
      if (mine.some(i => wanted.includes(i))) x.classList.add('hl');
    });
  }
  document.addEventListener('mouseover', e => {
    const el = e.target.closest && e.target.closest('.rb-point[data-idx], .rb-chip');
    if (el) setHighlight(el, true);
  });
  document.addEventListener('mouseout', e => {
    const el = e.target.closest && e.target.closest('.rb-point[data-idx], .rb-chip');
    if (el) setHighlight(el, false);
  });

  window.initRangeBars = initRangeBars;
  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', () => initRangeBars());
  } else {
    initRangeBars();
  }
})();


/* ==========================================================================
   Live refresh
   Polls /staff/changes for a fingerprint of the rows in the current date
   range. When it changes, the dashboard's card list is re-fetched and
   swapped in place (no full page reload), keeping the person's expanded
   cards, selection, sort and filters.
   ========================================================================== */
(function () {
  const POLL_MS = 8000;
  let lastSig = null;
  let polling = false;

  function isBusy() {
    if (document.hidden) return true;
    const active = document.activeElement;
    if (active && active.matches && active.matches('input, textarea, select') &&
        active.closest('.staff-content')) return true;
    if (document.querySelector('.modal-overlay.open, .card-context-menu.open')) return true;
    // A running tutorial points at cards; don't swap them out from under it.
    if (document.querySelector('.tutorial-overlay.open, .tutorial-spotlight.open')) return true;
    // Bulk AI-read job in progress. (convertAllPollTimer is never reset to
    // null after a job, so ocrBatchRunning is the reliable "running" flag.)
    if (window.ocrBatchRunning) return true;
    return false;
  }

  async function refreshContent() {
    const res = await fetch('/staff' + window.location.search, { cache: 'no-store' });
    if (res.redirected || !res.ok) {
      window.location.reload();
      return false;
    }
    const html = await res.text();
    const doc = new DOMParser().parseFromString(html, 'text/html');
    const newContent = doc.querySelector('.staff-content');
    const content = document.querySelector('.staff-content');
    if (!newContent || !content) {
      window.location.reload();
      return false;
    }

    // Re-check: the person may have started something while we fetched.
    if (isBusy()) return false;

    // Snapshot state before the swap.
    const oldIds = new Set(Array.from(document.querySelectorAll('.inspection-card'))
      .map(c => c.dataset.id));
    const expandedIds = new Set(Array.from(document.querySelectorAll('.inspection-card.expanded'))
      .map(c => c.dataset.id));
    const scrollY = window.scrollY;

    content.innerHTML = newContent.innerHTML;

    // Pill counts live outside .staff-content.
    const newCounts = doc.querySelectorAll('.filter-pill .count');
    document.querySelectorAll('.filter-pill .count').forEach((el, i) => {
      if (newCounts[i]) el.textContent = newCounts[i].textContent;
    });

    const cards = Array.from(document.querySelectorAll('.inspection-card'));
    const newIds = new Set(cards.map(c => c.dataset.id));

    // Expanded cards.
    cards.forEach(card => {
      if (expandedIds.has(card.dataset.id)) {
        card.classList.add('expanded');
        const header = card.querySelector('.ic-header');
        if (header) header.setAttribute('aria-expanded', 'true');
      }
    });

    // Selection (drop ids that no longer exist).
    Array.from(selectedCardIds).forEach(id => { if (!newIds.has(id)) selectedCardIds.delete(id); });
    cards.forEach(card => {
      const cb = card.querySelector('.card-select-checkbox');
      if (cb) cb.checked = selectedCardIds.has(card.dataset.id);
    });
    const countEl = document.getElementById('selected-count');
    if (countEl) countEl.textContent = selectedCardIds.size;
    const delBtn = document.getElementById('delete-selected-btn');
    if (delBtn) delBtn.style.display = selectedCardIds.size > 0 ? 'inline-flex' : 'none';

    // Sort + filters.
    const sortSelect = document.getElementById('sort-select');
    applySort(sortSelect ? sortSelect.value : currentSort);
    applyFilters();

    syncExpandAllButton();
    cards.forEach(updateCardCompletionState);
    if (typeof applyTimeFormat === 'function') applyTimeFormat();
    if (typeof window.initRangeBars === 'function') window.initRangeBars();

    window.scrollTo(0, scrollY);

    let added = 0;
    newIds.forEach(id => { if (!oldIds.has(id)) added++; });
    if (added > 0) {
      showToast(added === 1 ? '1 new inspection added' : `${added} new inspections added`);
    }
    return true;
  }

  async function poll() {
    if (polling) return;
    polling = true;
    try {
      const res = await fetch('/staff/changes' + window.location.search, { cache: 'no-store' });
      if (!res.ok) return;
      const data = await res.json();
      if (lastSig === null) {           // first run: take the baseline only
        lastSig = data.sig;
        return;
      }
      if (data.sig === lastSig) return;
      if (isBusy()) return;             // try again next poll
      if (await refreshContent()) lastSig = data.sig;
    } catch (err) {
      // Network hiccup / server restarting: stay quiet, retry next poll.
    } finally {
      polling = false;
    }
  }

  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', poll);
  } else {
    poll();
  }
  setInterval(poll, POLL_MS);
  document.addEventListener('visibilitychange', () => {
    if (!document.hidden) poll();
  });
})();
