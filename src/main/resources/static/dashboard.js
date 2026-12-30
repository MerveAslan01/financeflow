const accountForm = document.querySelector('#account-form');
const transferForm = document.querySelector('#transfer-form');
const source = transferForm.elements.sourceId;
const destination = transferForm.elements.destinationId;
const historyAccount = document.querySelector('#history-account');
const accountSort = document.querySelector('#account-sort');
const clearHistoryFilters = document.querySelector('#clear-history-filters');
const accountSearch = document.querySelector('#account-search');
const historySearchForm = document.querySelector('#history-search-form');
const historySearch = document.querySelector('#history-search');
const copyStatus = document.querySelector('#copy-status');
const historySort = document.querySelector('#history-sort');
const historyFrom = document.querySelector('#history-from');
const historyTo = document.querySelector('#history-to');
const direction = document.querySelector('#direction');
const accountsList = document.querySelector('#accounts');
const historyList = document.querySelector('#history');
const accountsStatus = document.querySelector('#accounts-status');
const historyStatus = document.querySelector('#history-status');
const previous = document.querySelector('#previous');
const next = document.querySelector('#next');
const downloadHistory = document.querySelector('#download-history');
const pageSize = 20;
const currency = new Intl.NumberFormat('tr-TR', { style: 'currency', currency: 'TRY' });
const date = new Intl.DateTimeFormat('tr-TR', { dateStyle: 'short', timeStyle: 'short', timeZone: 'Europe/Istanbul' });

let accounts = [];
let accountsLoaded = false;
let page = 0;
let historyRows = [];
let descriptionFilter = '';
let historyRequest;
let pendingTransfer;
let submittingTransfer = false;

function status(element, message, error = false) {
  element.textContent = message;
  element.classList.toggle('error', error);
}

async function request(path, options) {
  const response = await fetch(path, options);
  if (!response.ok) {
    const error = new Error({
      400: 'Girdiğiniz bilgileri kontrol edin.',
      404: 'Hesap bulunamadı.',
      409: 'Bu transfer isteği daha önce farklı bilgilerle kullanıldı.',
      422: 'Bakiye yetersiz veya alıcı hesabın bakiye sınırı aşıldı.'
    }[response.status] ?? 'İşlem tamamlanamadı. Tekrar deneyin.');
    error.status = response.status;
    throw error;
  }
  return JSON.parse(await response.text(), (key, value, context) =>
    (key === 'balance' || key === 'amount') && context?.source ? context.source : value);
}

function listItem(text) {
  const item = document.createElement('li');
  item.textContent = text;
  return item;
}

function updateOptions(select, available, fallback = '') {
  const selected = select.value;
  select.replaceChildren(new Option('Hesap seçin', ''), ...available.map(account =>
    new Option(`${account.name} · ${account.id.slice(0, 8)}`, account.id)));
  select.value = available.some(account => account.id === selected) ? selected : fallback;
}

function updateDestination() {
  updateOptions(destination, accounts.filter(account => account.id !== source.value));
}

function balanceInKurus(balance) {
  const [whole, fraction = ''] = String(balance).split('.');
  return BigInt(whole + fraction.padEnd(2, '0'));
}

function renderAccounts() {
  if (!accountsLoaded) return;
  const query = accountSearch.value.trim().normalize('NFC').toLocaleLowerCase('tr-TR');
  const matchesName = name => name.normalize('NFC').toLocaleLowerCase('tr-TR').includes(query);
  const visible = accounts.filter(account => matchesName(account.name));
  if (accountSort.value !== 'name') {
    const order = accountSort.value === 'balance-desc' ? -1 : 1;
    visible.sort((left, right) => {
      const a = balanceInKurus(left.balance);
      const b = balanceInKurus(right.balance);
      return a === b ? 0 : (a < b ? -order : order);
    });
  }
  accountsList.replaceChildren(...visible.map(account =>
    listItem(`${account.name} · ${account.id.slice(0, 8)} · ${currency.format(account.balance)}`)));
  status(accountsStatus, visible.length ? '' : accounts.length ? 'Aramaya uyan hesap yok.' : 'Henüz hesap yok.');
}

async function loadAccounts() {
  try {
    accounts = await request('/api/accounts');
    accountsLoaded = true;
    renderAccounts();
    updateOptions(source, accounts);
    updateDestination();
    updateOptions(historyAccount, accounts, accounts[0]?.id ?? '');
    transferForm.querySelector('button').disabled = submittingTransfer || accounts.length < 2;
  } catch {
    status(accountsStatus, 'Hesaplar yüklenemedi. Sayfayı yenileyip tekrar deneyin.', true);
  }
}

async function loadHistory() {
  historyRequest?.abort();
  historyRequest = new AbortController();
  const { signal } = historyRequest;
  const id = historyAccount.value;
  const currentPage = page;
  if (currentPage === 0) {
    historyRows = [];
    historyList.replaceChildren();
  }
  status(copyStatus, '');
  downloadHistory.disabled = true;
  previous.disabled = true;
  next.disabled = true;
  status(historyStatus, id ? 'İşlemler yükleniyor…' : 'İşlemleri görmek için hesap seçin.');
  if (!id) return;

  const query = new URLSearchParams({ page: currentPage, size: pageSize, direction: direction.value,
    sort: historySort.value });
  if (historyFrom.value && historyTo.value && historyFrom.value > historyTo.value) {
    status(historyStatus, 'Başlangıç tarihi bitiş tarihinden sonra olamaz.', true);
    return;
  }
  if (descriptionFilter) query.set('description', descriptionFilter);
  if (historyFrom.value) query.set('from', historyFrom.value);
  if (historyTo.value) query.set('to', historyTo.value);
  try {
    const transfers = await request(`/api/accounts/${id}/transfers?${query}`, { signal });
    if (signal.aborted) return;
    if (!transfers.length && currentPage > 0) {
      page = currentPage - 1;
      status(historyStatus, 'Son sayfaya ulaştınız.');
      previous.disabled = page === 0;
      downloadHistory.disabled = !historyRows.length;
      return;
    }
    const names = new Map(accounts.map(account => [account.id, account.name]));
    historyRows = transfers.map(transfer => {
      const incoming = transfer.destinationId === id;
      const other = incoming ? transfer.sourceId : transfer.destinationId;
      return { id: transfer.id, direction: incoming ? 'Gelen' : 'Giden', other: names.get(other) ?? other,
        amount: transfer.amount, createdAt: transfer.createdAt, description: transfer.description ?? '' };
    });
    historyList.replaceChildren(...historyRows.map(historyItem));
    downloadHistory.disabled = !historyRows.length;
    status(historyStatus, transfers.length ? `Sayfa ${currentPage + 1}` : 'Bu filtreye uyan işlem yok.');
    previous.disabled = currentPage === 0;
    next.disabled = transfers.length < pageSize;
  } catch {
    if (!signal.aborted) {
      status(historyStatus, 'İşlem geçmişi yüklenemedi.', true);
      previous.disabled = currentPage === 0;
    }
  }
}

function historyItem(row) {
  const item = listItem([row.direction, row.other, currency.format(row.amount),
    date.format(new Date(row.createdAt)), row.description].filter(Boolean).join(' · '));
  const button = document.createElement('button');
  button.type = 'button';
  button.className = 'copy-transfer';
  button.textContent = 'İşlem kimliğini kopyala';
  button.addEventListener('click', async () => {
    try {
      await navigator.clipboard.writeText(row.id);
      status(copyStatus, 'İşlem kimliği kopyalandı.');
    } catch {
      status(copyStatus, `Kopyalanamadı. İşlem kimliği: ${row.id}`, true);
    }
  });
  item.append(button);
  return item;
}

function resetHistory() {
  page = 0;
  return loadHistory();
}

function amount(value) {
  const normalized = value.trim().replace(',', '.');
  if (!/^\d{1,16}(\.\d{1,2})?$/.test(normalized)) {
    throw new Error('Tutarı en fazla iki ondalık basamakla girin.');
  }
  return normalized;
}

function post(path, body, headers = {}) {
  return request(path, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', ...headers },
    body: JSON.stringify(body)
  });
}

accountForm.addEventListener('submit', async event => {
  event.preventDefault();
  const button = accountForm.querySelector('button');
  const message = accountForm.querySelector('.status');
  if (button.disabled) return;
  button.disabled = true;
  try {
    const name = accountForm.elements.name.value.trim();
    if (!name) throw new Error('Hesap adı girin.');
    const account = await post('/api/accounts', { name, balance: amount(accountForm.elements.balance.value) });
    accountForm.reset();
    status(message, 'Hesap açıldı.');
    await loadAccounts();
    historyAccount.value = account.id;
    await resetHistory();
  } catch (error) {
    status(message, error.message, true);
  } finally {
    button.disabled = false;
  }
});

transferForm.addEventListener('submit', async event => {
  event.preventDefault();
  const button = transferForm.querySelector('button');
  const message = transferForm.querySelector('.status');
  if (button.disabled) return;
  submittingTransfer = true;
  button.disabled = true;
  try {
    const body = { sourceId: source.value, destinationId: destination.value,
      amount: amount(transferForm.elements.amount.value),
      description: transferForm.elements.description.value.trim() };
    if (Number(body.amount) === 0) throw new Error('Transfer tutarı sıfırdan büyük olmalı.');
    const signature = JSON.stringify(body);
    if (pendingTransfer?.signature !== signature) {
      pendingTransfer = { signature, key: crypto.randomUUID() };
    }
    await post('/api/transfers', body, { 'Idempotency-Key': pendingTransfer.key });
    pendingTransfer = undefined;
    transferForm.elements.amount.value = '';
    transferForm.elements.description.value = '';
    status(message, 'Transfer tamamlandı.');
    await loadAccounts();
    await resetHistory();
  } catch (error) {
    if (error.status >= 400 && error.status < 500) pendingTransfer = undefined;
    status(message, error.message, true);
  } finally {
    submittingTransfer = false;
    button.disabled = accounts.length < 2;
  }
});

function csvCell(value) {
  const text = String(value);
  // Prevent user-entered text from being evaluated as a spreadsheet formula.
  const safe = /^[\t\r\n]|^\s*[=+@-]/.test(text) ? "'" + text : text;
  return '"' + safe.replaceAll('"', '""') + '"';
}

downloadHistory.addEventListener('click', () => {
  const columns = ['Yön', 'Karşı hesap', 'Tutar (TRY)', 'Tarih (UTC)', 'Açıklama', 'İşlem kimliği'];
  const values = historyRows.map(row =>
    [row.direction, row.other, String(row.amount).replace('.', ','), row.createdAt, row.description, row.id]);
  const csv = [columns, ...values].map(row => row.map(csvCell).join(';')).join('\r\n');
  const url = URL.createObjectURL(new Blob(['\uFEFF', csv], { type: 'text/csv;charset=utf-8' }));
  const link = document.createElement('a');
  link.href = url;
  link.download = `financeflow-${historyAccount.value.slice(0, 8)}-${direction.value}-${page + 1}.csv`;
  link.click();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
});

historySearchForm.addEventListener('submit', event => {
  event.preventDefault();
  descriptionFilter = historySearch.value.trim();
  resetHistory();
});
clearHistoryFilters.addEventListener('click', () => {
  direction.value = 'all';
  historySort.value = 'newest';
  historyFrom.value = '';
  historyTo.value = '';
  historySearch.value = '';
  descriptionFilter = '';
  return resetHistory();
});
accountSort.addEventListener('change', renderAccounts);
source.addEventListener('change', updateDestination);
historyAccount.addEventListener('change', resetHistory);
direction.addEventListener('change', resetHistory);
historySort.addEventListener('change', resetHistory);
historyFrom.addEventListener('change', resetHistory);
historyTo.addEventListener('change', resetHistory);
accountSearch.addEventListener('input', renderAccounts);
previous.addEventListener('click', () => { page -= 1; loadHistory(); });
next.addEventListener('click', () => { page += 1; loadHistory(); });

async function initialize() {
  await loadAccounts();
  await loadHistory();
}

initialize();
