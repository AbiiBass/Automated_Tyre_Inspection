/* ==========================================================================
   SMRT Fleet Overview Logic
   ========================================================================== */

function showToast(msg, isError) {
  const t = document.getElementById('toast');
  t.textContent = msg;
  t.classList.toggle('error', !!isError);
  t.classList.add('show');
  setTimeout(() => t.classList.remove('show'), 2800);
}

/* ---------------------------- Download all data ---------------------------- */
async function downloadFleetData() {
  const btn = document.getElementById('fleet-download-btn');
  const originalHtml = btn.innerHTML;
  btn.disabled = true;
  btn.innerHTML = '<i class="fa fa-spinner fa-spin" aria-hidden="true"></i> Preparing...';

  try {
    const res = await fetch('/staff/fleet_overview/download');
    if (!res.ok) {
      const data = await res.json();
      throw new Error(data.error || 'Could not prepare the download.');
    }
    const blob = await res.blob();
    const disposition = res.headers.get('Content-Disposition') || '';
    let filename = 'fleet_overview.xlsx';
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
    showToast('Fleet history downloaded ✔');
  } catch (err) {
    showToast(err.message, true);
  } finally {
    btn.disabled = false;
    btn.innerHTML = originalHtml;
  }
}

/* ---------------------------- Vehicle detail + charts ---------------------------- */
let fleetOdometerChartInstance = null;
let fleetTyreChartInstance = null;
let fleetWearChartInstance = null;

const FLEET_CHART_PALETTE = [
  '#C8102E', '#A9772C', '#2E7D4F', '#1f6feb', '#8e44ad',
  '#e67e22', '#16a085', '#d35400', '#2c3e50', '#7f8c8d',
];

async function openFleetDetail(vehicleType, plate) {
  document.getElementById('fleet-detail-title').innerHTML =
    `<i class="fa fa-car" aria-hidden="true"></i> ${plate}`;
  document.getElementById('fleet-detail-loading').style.display = 'block';
  document.getElementById('fleet-detail-content').style.display = 'none';
  document.getElementById('fleet-detail-overlay').classList.add('open');

  try {
    const res = await fetch(`/staff/fleet_overview/vehicle?type=${encodeURIComponent(vehicleType)}&plate=${encodeURIComponent(plate)}`);
    const data = await res.json();
    if (!res.ok) throw new Error(data.error || "Could not load this vehicle's history.");

    document.getElementById('fleet-detail-title').innerHTML =
      `<i class="fa fa-car" aria-hidden="true"></i> ${data.plate} ` +
      `<span class="fleet-detail-subtitle">${data.vehicle_label}</span>`;

    renderFleetLatestGrid(data);
    renderFleetCharts(data);

    document.getElementById('fleet-detail-loading').style.display = 'none';
    document.getElementById('fleet-detail-content').style.display = 'block';
  } catch (err) {
    closeFleetDetail();
    showToast(err.message, true);
  }
}

function closeFleetDetail() {
  document.getElementById('fleet-detail-overlay').classList.remove('open');
}

function renderFleetLatestGrid(data) {
  const grid = document.getElementById('fleet-latest-grid');
  const items = [
    { label: 'Last Updated', value: data.latest.date || '—' },
    { label: 'Odometer', value: data.latest.odometer_text || '—' },
    { label: 'Entered By', value: data.latest.entered_by || '—' },
  ];
  if (data.route_type) {
    items.push({ label: 'Route', value: data.route_type === 'trunk' ? 'Trunk' : 'Feeder' });
  }

  let html = items.map(it =>
    `<div class="fleet-latest-item"><div class="col-label">${it.label}</div><div class="col-value">${it.value}</div></div>`
  ).join('');
  grid.innerHTML = html;

  const tyreEntries = Object.entries(data.latest.tyres || {});
  const tyreWrap = document.createElement('div');
  tyreWrap.className = 'fleet-tyre-chip-row';
  if (tyreEntries.length === 0) {
    tyreWrap.innerHTML = '<span class="route-na">No tyre readings in the latest snapshot.</span>';
  } else {
    tyreEntries.forEach(([code, val]) => {
      const flagged = Number(val) > 3.2;
      const chip = document.createElement('span');
      chip.className = 'tyre-chip' + (flagged ? ' flag' : '');
      chip.textContent = `${code} ${val} mm`;
      tyreWrap.appendChild(chip);
    });
  }
  grid.appendChild(tyreWrap);
}

function renderFleetCharts(data) {
  const unavailableBanner = document.getElementById('fleet-chart-unavailable');
  const chartBlocks = document.getElementById('fleet-chart-blocks');

  if (typeof Chart === 'undefined') {
    // The Chart.js CDN script didn't load (offline, blocked, CDN hiccup,
    // etc). Fail visibly with a helpful message instead of throwing
    // "Chart is not defined" and leaving the modal looking broken. The
    // canvases themselves are left untouched (just hidden) so charts can
    // still render normally the next time this modal opens, if Chart.js
    // becomes available again (e.g. after a page reload).
    if (unavailableBanner) unavailableBanner.style.display = 'block';
    if (chartBlocks) chartBlocks.style.display = 'none';
    return;
  }
  if (unavailableBanner) unavailableBanner.style.display = 'none';
  if (chartBlocks) chartBlocks.style.display = 'block';

  const labels = data.history.map(h => h.date);

  if (fleetOdometerChartInstance) fleetOdometerChartInstance.destroy();
  const odoCtx = document.getElementById('fleet-odometer-chart').getContext('2d');
  fleetOdometerChartInstance = new Chart(odoCtx, {
    type: 'line',
    data: {
      labels,
      datasets: [{
        label: 'Odometer (km)',
        data: data.history.map(h => h.odometer_value),
        borderColor: '#C8102E',
        backgroundColor: 'rgba(200,16,46,0.12)',
        tension: 0.25,
        spanGaps: true,
        fill: true,
      }],
    },
    options: {
      responsive: true,
      plugins: { legend: { display: false } },
      scales: { y: { beginAtZero: false } },
    },
  });

  const tyreCodes = [];
  data.history.forEach(h => {
    Object.keys(h.tyres || {}).forEach(code => {
      if (!tyreCodes.includes(code)) tyreCodes.push(code);
    });
  });

  const datasets = tyreCodes.map((code, i) => ({
    label: code,
    data: data.history.map(h => (h.tyres && h.tyres[code] !== undefined) ? h.tyres[code] : null),
    borderColor: FLEET_CHART_PALETTE[i % FLEET_CHART_PALETTE.length],
    tension: 0.25,
    spanGaps: true,
  }));

  if (fleetTyreChartInstance) fleetTyreChartInstance.destroy();
  const tyreCtx = document.getElementById('fleet-tyre-chart').getContext('2d');
  fleetTyreChartInstance = new Chart(tyreCtx, {
    type: 'line',
    data: { labels, datasets },
    options: {
      responsive: true,
      plugins: { legend: { display: true, position: 'bottom' } },
      scales: { y: { beginAtZero: true } },
    },
  });

  renderFleetWearChart(data, labels, tyreCodes);
}

/* Wear rates are tiny numbers (e.g. 0.00031 mm/km): show 3 significant digits. */
function fmtWear(v) {
  return String(Number(Number(v).toPrecision(3)));
}

function renderFleetWearChart(data, labels, tyreCodes) {
  const canvas = document.getElementById('fleet-wear-chart');
  const emptyBox = document.getElementById('fleet-wear-empty');
  const summaryWrap = document.getElementById('fleet-wear-summary-wrap');
  const summaryRow = document.getElementById('fleet-wear-summary');

  if (fleetWearChartInstance) { fleetWearChartInstance.destroy(); fleetWearChartInstance = null; }

  const datasets = tyreCodes.map((code, i) => ({
    label: code,
    data: data.history.map(h => (h.wear && h.wear[code] !== undefined) ? h.wear[code] : null),
    borderColor: FLEET_CHART_PALETTE[i % FLEET_CHART_PALETTE.length],   // same colour as in the tread chart
    tension: 0.25,
    spanGaps: true,
  }));

  const hasData = datasets.some(ds => ds.data.some(v => v !== null && v !== undefined));
  canvas.style.display = hasData ? 'block' : 'none';
  emptyBox.style.display = hasData ? 'none' : 'flex';

  // Average wear per tyre (total tread lost / total km), as chips under the chart.
  summaryRow.innerHTML = '';
  const summary = data.wear_summary || {};
  let chips = 0;
  tyreCodes.forEach((code, i) => {
    const v = summary[code];
    if (v === null || v === undefined) return;
    const chip = document.createElement('span');
    chip.className = 'tyre-chip fleet-wear-chip';
    chip.style.boxShadow = `inset 4px 0 0 ${FLEET_CHART_PALETTE[i % FLEET_CHART_PALETTE.length]}`;
    chip.textContent = `${code} ${fmtWear(v)}`;
    summaryRow.appendChild(chip);
    chips++;
  });
  summaryWrap.style.display = chips ? 'block' : 'none';

  if (!hasData) return;
  fleetWearChartInstance = new Chart(canvas.getContext('2d'), {
    type: 'line',
    data: { labels, datasets },
    options: {
      responsive: true,
      plugins: {
        legend: { display: true, position: 'bottom' },
        tooltip: {
          callbacks: {
            label: ctx => `${ctx.dataset.label}: ${fmtWear(ctx.parsed.y)} mm/km`,
          },
        },
      },
      scales: {
        y: { beginAtZero: true, ticks: { callback: v => fmtWear(v) } },
      },
    },
  });
}

/* ---------------------------- Right-click menu + selection mode ----------------------------
   Same flow as the Dashboard: right-click a row -> "To Delete" reveals the
   checkboxes (and pre-ticks that row) -> tick more -> Delete Selected.
   One row = one plate, so deleting a row removes that plate's whole history. */
let fleetContextTargetRow = null;
const selectedFleetRows = new Map();     // key -> { type, plate, snapshots }

function fleetRowKey(row) {
  return row.dataset.vehicleType + '|' + row.dataset.plate.toUpperCase();
}

function fleetInSelectionMode() {
  const page = document.querySelector('.staff-page');
  return !!page && page.classList.contains('selection-mode');
}

function showFleetContextMenu(evt, row) {
  evt.preventDefault();
  evt.stopPropagation();
  fleetContextTargetRow = row;
  const menu = document.getElementById('fleet-context-menu');
  // Keep the menu on-screen even if the right-click happens near an edge.
  menu.style.left = Math.min(evt.clientX, window.innerWidth - 180) + 'px';
  menu.style.top = Math.min(evt.clientY, window.innerHeight - 60) + 'px';
  menu.classList.add('open');
}

function hideFleetContextMenu() {
  const menu = document.getElementById('fleet-context-menu');
  if (menu) menu.classList.remove('open');
  fleetContextTargetRow = null;
}

document.addEventListener('click', hideFleetContextMenu);
document.addEventListener('scroll', hideFleetContextMenu, true);

function enableFleetSelectionMode(row) {
  hideFleetContextMenu();
  document.querySelector('.staff-page').classList.add('selection-mode');
  document.getElementById('fleet-cancel-selection-btn').style.display = 'inline-flex';

  // "To Delete" on a specific row pre-selects it, saving an extra click.
  if (row) {
    const checkbox = row.querySelector('.fleet-select-checkbox');
    if (checkbox) {
      checkbox.checked = true;
      toggleFleetRowSelection(row, true);
    }
  }
}

function disableFleetSelectionMode() {
  document.querySelector('.staff-page').classList.remove('selection-mode');
  document.getElementById('fleet-cancel-selection-btn').style.display = 'none';
  document.getElementById('fleet-delete-selected-btn').style.display = 'none';
  document.getElementById('fleet-selected-count').textContent = '0';
  selectedFleetRows.clear();
  document.querySelectorAll('.fleet-select-checkbox').forEach(cb => { cb.checked = false; });
  document.querySelectorAll('.fleet-row.selected').forEach(r => r.classList.remove('selected'));
}

function toggleFleetRowSelection(row, checked) {
  const key = fleetRowKey(row);
  if (checked) {
    selectedFleetRows.set(key, {
      type: row.dataset.vehicleType,
      plate: row.dataset.plate,
      snapshots: parseInt(row.dataset.snapshots, 10) || 0,
    });
  } else {
    selectedFleetRows.delete(key);
  }
  row.classList.toggle('selected', checked);
  document.getElementById('fleet-selected-count').textContent = selectedFleetRows.size;
  document.getElementById('fleet-delete-selected-btn').style.display =
    selectedFleetRows.size > 0 ? 'inline-flex' : 'none';
}

// In selection mode a row click ticks/unticks it; otherwise it opens the detail.
function onFleetRowClick(row) {
  if (fleetInSelectionMode()) {
    const checkbox = row.querySelector('.fleet-select-checkbox');
    checkbox.checked = !checkbox.checked;
    toggleFleetRowSelection(row, checkbox.checked);
    return;
  }
  openFleetDetail(row.dataset.vehicleType, row.dataset.plate);
}

/* ---------------------------- Delete selected vehicles ---------------------------- */
function openDeleteFleetSelectedWarning() {
  if (selectedFleetRows.size === 0) return;
  const plates = selectedFleetRows.size;
  let snapshots = 0;
  selectedFleetRows.forEach(v => { snapshots += v.snapshots; });
  document.getElementById('fleet-delete-selected-text').innerHTML =
    `Delete the <strong>${plates}</strong> selected vehicle${plates === 1 ? '' : 's'} and all ` +
    `<strong>${snapshots}</strong> of ${plates === 1 ? 'its' : 'their'} history snapshot${snapshots === 1 ? '' : 's'} ` +
    `from Fleet Overview? The Dashboard is not affected. This cannot be undone.`;
  document.getElementById('fleet-delete-selected-overlay').classList.add('open');
}

function closeDeleteFleetSelectedWarning() {
  document.getElementById('fleet-delete-selected-overlay').classList.remove('open');
}

async function confirmDeleteFleetSelected() {
  const btn = document.getElementById('fleet-delete-selected-confirm-btn');
  const originalHtml = btn.innerHTML;
  btn.disabled = true;
  btn.innerHTML = '<i class="fa fa-spinner fa-spin" aria-hidden="true"></i> Deleting...';

  try {
    const res = await fetch('/staff/fleet_overview/delete_selected', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        items: Array.from(selectedFleetRows.values()).map(v => ({ type: v.type, plate: v.plate })),
      }),
    });
    const data = await res.json();
    if (!res.ok) throw new Error(data.error || 'Could not delete the selected vehicles.');

    showToast(`${data.deleted} vehicle${data.deleted === 1 ? '' : 's'} deleted.`);
    closeDeleteFleetSelectedWarning();
    setTimeout(() => window.location.reload(), 400);
  } catch (err) {
    showToast(err.message, true);
    btn.disabled = false;
    btn.innerHTML = originalHtml;
  }
}

/* ---------------------------- Restore removed vehicles ---------------------------- */
async function restoreRemovedFleet() {
  const btn = document.getElementById('fleet-restore-btn');
  if (btn) btn.disabled = true;
  try {
    const res = await fetch('/staff/fleet_overview/restore', { method: 'POST' });
    const data = await res.json();
    if (!res.ok) throw new Error(data.error || 'Could not restore the removed vehicles.');
    showToast('Removed vehicles restored.');
    setTimeout(() => window.location.reload(), 400);
  } catch (err) {
    showToast(err.message, true);
    if (btn) btn.disabled = false;
  }
}

/* ---------------------------- Clear Fleet History ---------------------------- */
function openClearFleetWarning() {
  document.getElementById('clear-fleet-password-input').value = '';
  document.getElementById('clear-fleet-password-input').type = 'password';
  document.getElementById('clear-fleet-password-toggle-icon').className = 'fa fa-eye';
  document.getElementById('clear-fleet-error').style.display = 'none';
  document.getElementById('clear-fleet-warning-overlay').classList.add('open');
}

function closeClearFleetWarning() {
  document.getElementById('clear-fleet-warning-overlay').classList.remove('open');
}

function toggleClearFleetPasswordVisibility() {
  const input = document.getElementById('clear-fleet-password-input');
  const icon = document.getElementById('clear-fleet-password-toggle-icon');
  const isHidden = input.type === 'password';
  input.type = isHidden ? 'text' : 'password';
  icon.classList.toggle('fa-eye', !isHidden);
  icon.classList.toggle('fa-eye-slash', isHidden);
}

async function confirmClearFleet() {
  const password = document.getElementById('clear-fleet-password-input').value;
  const errorBox = document.getElementById('clear-fleet-error');
  const errorText = document.getElementById('clear-fleet-error-text');

  if (!password) {
    errorText.textContent = 'Please enter your password.';
    errorBox.style.display = 'flex';
    return;
  }

  const btn = document.getElementById('clear-fleet-confirm-btn');
  const originalHtml = btn.innerHTML;
  btn.disabled = true;
  btn.innerHTML = '<i class="fa fa-spinner fa-spin" aria-hidden="true"></i> Deleting...';

  try {
    const res = await fetch('/staff/fleet_overview/clear', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ password }),
    });
    const data = await res.json();
    if (!res.ok) {
      errorText.textContent = data.error || 'Incorrect password. Please try again.';
      errorBox.style.display = 'flex';
      btn.disabled = false;
      btn.innerHTML = originalHtml;
      return;
    }
    showToast('Fleet history cleared.');
    closeClearFleetWarning();
    setTimeout(() => window.location.reload(), 500);
  } catch (err) {
    errorText.textContent = 'Something went wrong. Please try again.';
    errorBox.style.display = 'flex';
    btn.disabled = false;
    btn.innerHTML = originalHtml;
  }
}
