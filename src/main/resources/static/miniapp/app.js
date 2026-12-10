"use strict";

const tg = window.Telegram?.WebApp;
const get = id => document.getElementById(id);
let state;
let view = "resume";
let polling = false;

async function api(path, body) {
  const headers = { "X-Telegram-Init-Data": tg.initData };
  if (body && !(body instanceof FormData)) headers["Content-Type"] = "application/json";
  const response = await fetch("./api/" + path, {
    method: body === undefined ? "GET" : "POST", headers, cache: "no-store",
    body: body instanceof FormData ? body : body === undefined ? undefined : JSON.stringify(body)
  });
  const text = await response.text();
  if (!response.ok) {
    let message;
    try { message = JSON.parse(text).detail; } catch { /* HTTP error without JSON */ }
    throw new Error(message || "Не удалось выполнить запрос.");
  }
  return text ? JSON.parse(text) : null;
}

function node(tag, text, className) {
  const element = document.createElement(tag);
  element.textContent = text;
  if (className) element.className = className;
  return element;
}

function show(next) {
  view = next;
  for (const button of document.querySelectorAll("nav button")) {
    button.setAttribute("aria-pressed", String(button.dataset.view === view));
    get(button.dataset.view).hidden = button.dataset.view !== view || !state;
  }
}

function cards(report) {
  get("results").textContent = report
    ? `Найдено подходящих: ${report.recommendations.length} · Проверено: ${report.evaluated}`
    : "Для этого резюме пока нет подборки.";
  get("cards").replaceChildren();
  if (!report) return;
  for (const item of report.recommendations) {
    const analysis = item.analysis;
    const card = node("article", "");
    card.append(node("h2", analysis.title), node("p", [analysis.employer, `${analysis.score}/100`].filter(Boolean).join(" · "), "muted"));
    if (analysis.summary) card.append(node("p", analysis.summary));
    if (analysis.availability !== "OPEN") card.append(node("p", "Проверь, открыт ли приём откликов.", "muted"));
    if (analysis.contact) card.append(node("p", "Контакт: " + analysis.contact));
    const url = new URL(item.url, location.href);
    if (["https:", "http:"].includes(url.protocol)) {
      const link = node("a", "Открыть вакансию", "link");
      link.href = url.href;
      link.target = "_blank";
      link.rel = "noopener noreferrer";
      card.append(link);
    }
    if (analysis.messageDraft) {
      const draft = node("details", "");
      draft.append(node("summary", "Черновик сообщения"), node("p", analysis.messageDraft));
      card.append(draft);
    }
    get("cards").append(card);
  }
  if (report.issues.length) {
    const details = node("details", "");
    details.append(node("summary", "Проблемы при поиске"));
    for (const message of new Set(report.issues.map(issue => issue.message))) details.append(node("p", message));
    get("cards").append(details);
  }
}

async function reload() {
  state = await api("state");
  const p = state.active.profile;
  get("attempts").textContent = state.attempts === null ? "Без лимита" : "Поисков осталось: " + state.attempts;
  get("resumes").replaceChildren(...state.resumes.map(r => new Option(r.title || `Резюме ${r.position}`, r.id)));
  get("resumes").value = state.active.id;
  get("profileState").textContent = state.active.confirmed ? "Профиль подтверждён" : "Проверь профиль перед поиском";
  get("goal").textContent = p.goal || "Добавь резюме или опиши, какую работу ищешь.";
  get("profile").textContent = [
    p.experience, p.skills.join(", "), ...p.hardRequirements, ...p.preferences
  ].filter(Boolean).join("\n");
  get("region").value = p.searchRegion || "";
  get("city").elements.city.value = p.searchCity || "";
  get("confirm").disabled = state.active.confirmed || !p.goal;
  get("search").disabled = polling || !state.active.confirmed || state.attempts === 0;
  cards(state.latest);
  show(view);
}

async function action(element, fn) {
  element.disabled = true;
  get("status").textContent = "";
  try { await fn(); } catch (e) { get("status").textContent = e.message; }
  finally {
    if (element !== get("confirm") && element !== get("search")) element.disabled = false;
    if (state) {
      get("confirm").disabled = state.active.confirmed || !state.active.profile.goal;
      get("search").disabled = polling || !state.active.confirmed || state.attempts === 0;
    }
  }
}

async function waitForSearch() {
  if (polling) return;
  polling = true;
  get("search").disabled = true;
  try {
    while (true) {
      const job = await api("search");
      if (!job.running) {
        get("status").textContent = job.error || "";
        break;
      }
      get("status").textContent = "Ищем вакансии…";
      await new Promise(resolve => setTimeout(resolve, 2500));
    }
  } finally {
    polling = false;
    await reload();
  }
}

function submit(id, fn) {
  get(id).addEventListener("submit", event => {
    event.preventDefault();
    action(event.submitter, () => fn(event.currentTarget));
  });
}

async function start() {
  if (!tg?.initData) {
    get("status").textContent = "Открой CareerAgent из Telegram.";
    return;
  }
  tg.ready();
  tg.expand();
  await reload();
  get("status").textContent = "";
  if ((await api("search")).running) {
    show("vacancies");
    await waitForSearch();
  }
}

for (const button of document.querySelectorAll("nav button")) button.onclick = () => show(button.dataset.view);
get("new").onclick = event => action(event.currentTarget, async () => { await api("resumes", {}); await reload(); });
get("resumes").onchange = event => action(event.currentTarget, async () => {
  await api(`resumes/${event.currentTarget.value}/select`, {}); await reload();
});
get("region").onchange = event => action(event.currentTarget, async () => {
  await api("region", { value: event.currentTarget.value }); await reload();
});
get("confirm").onclick = event => action(event.currentTarget, async () => {
  await api("confirm", { revision: state.active.revision }); await reload();
});
get("search").onclick = event => action(event.currentTarget, async () => {
  await api("search", {}); await waitForSearch();
});
submit("pdf", async form => {
  const result = await api("resume", new FormData(form)); form.reset(); await reload();
  get("status").textContent = [result.reply, ...result.questions].join("\n");
});
submit("message", async form => {
  const result = await api("message", { revision: state.active.revision, text: form.elements.text.value });
  form.reset(); await reload();
  get("status").textContent = [result.reply, ...result.questions].join("\n");
});
submit("city", async form => {
  await api("city", { name: form.elements.city.value.trim() || "-" }); await reload();
});
start().catch(error => { get("status").textContent = error.message; });
