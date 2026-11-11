  /* ================================================================
     ESTADO
  ================================================================ */
  let CATEGORIAS     = [];
  let categoriaAtiva = "todos";
  let termoBusca     = "";
  let saveTimer      = null;
  let classificados  = false;
  let limitesExibicao = {};
  let modoSelecao    = false;
  let selecionados   = new Set();
  let ultimoClicado  = null;
  let mostrarAntigos = false;
  function debounce(fn, ms) {
      let timer;
      return (...args) => { clearTimeout(timer); timer = setTimeout(() => fn(...args), ms); };
  }

  /* Lê tokens do tema ativo (estilo.css); fb = cor antiga (unidade.html, sem estilo.css) */
  function cssVar(nome, fb) {
      return getComputedStyle(document.documentElement).getPropertyValue(nome).trim() || fb;
  }
  function hexParaRgba(hex, a) {
      const h = hex.replace("#", "");
      const n = parseInt(h.length === 3 ? h.split("").map(c => c + c).join("") : h, 16);
      return `rgba(${(n >> 16) & 255}, ${(n >> 8) & 255}, ${n & 255}, ${a})`;
  }
  let ultimaListaGraficos = [];

  /* ================================================================
     FALLBACK
  ================================================================ */
  const FALLBACK = [
    { key:"switch",     label:"Switches / Roteadores",    icon:"🔀", cor:"#00adb5",
      regexNome:"sw-|switch|router|summit|xip",
      regexDescricao:"cisco|des-3|fast ethernet switch|internetwork operating",
      rangeIp:"", nomeExcluir:"", descExcluir:"", ipExcluir:"", filtroUsuario:"" },
    { key:"pc",         label:"Computadores / Notebooks", icon:"🖥️", cor:"#4e9af1",
      regexNome:"", regexDescricao:"windows|microsoft windows",
      rangeIp:"", nomeExcluir:"", descExcluir:"", ipExcluir:"", filtroUsuario:"" },
    { key:"impressora", label:"Impressoras",              icon:"🖨️", cor:"#f1914e",
      regexNome:"hp[0-9]|tag[0-9]|et788",
      regexDescricao:"lexmark|hp laser|hp ethernet multi|kyocera|epson built|printing system|print server|mfp",
      rangeIp:"", nomeExcluir:"", descExcluir:"", ipExcluir:"", filtroUsuario:"" },
    { key:"telefone",   label:"Telefonia / VoIP",         icon:"📞", cor:"#a56ef1",
      regexNome:"alcatel|voip",
      regexDescricao:"alcatel|avaya|voip",
      rangeIp:"", nomeExcluir:"", descExcluir:"", ipExcluir:"", filtroUsuario:"" },
    { key:"camera",     label:"Câmeras / Segurança",      icon:"📷", cor:"#f14e6e",
      regexNome:"cam-|nvr|dvr",
      regexDescricao:"nvr|dvr|cftv|hikvision|intelbras",
      rangeIp:"", nomeExcluir:"", descExcluir:"", ipExcluir:"", filtroUsuario:"" },
    { key:"wifi",       label:"Access Points / WiFi",     icon:"📶", cor:"#6ef1c3",
      regexNome:"ap-|wifi|wireless",
      regexDescricao:"ubiquiti|mikrotik|access point",
      rangeIp:"", nomeExcluir:"", descExcluir:"", ipExcluir:"", filtroUsuario:"" },
    { key:"servidor",   label:"Servidores / NAS",         icon:"🗄️", cor:"#f1e24e",
      regexNome:"serv-|server|nas-|srv-",
      regexDescricao:"linux|proxmox|esxi|vmware",
      rangeIp:"", nomeExcluir:"", descExcluir:"", ipExcluir:"", filtroUsuario:"" },
    { key:"outros",     label:"Outros",                   icon:"📦", cor:"#8899aa",
      regexNome:"", regexDescricao:"", rangeIp:"",
      nomeExcluir:"", descExcluir:"", ipExcluir:"", filtroUsuario:"" }
  ];

  /* ================================================================
     API
  ================================================================ */
  async function carregarCategorias() {
    try {
      const r = await fetch("/api/categorias");
      if (!r.ok) throw new Error("HTTP " + r.status);
      const d = await r.json();
      return Array.isArray(d) ? d : (d.categorias ?? FALLBACK);
    } catch (e) {
      console.warn("Usando fallback:", e.message);
      return FALLBACK;
    }
  }

  async function salvarCategorias(cats) {
    setSaveIndicator("saving");
    try {
      const r = await fetch("/api/categorias", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify(cats)
      });
      if (!r.ok) throw new Error("HTTP " + r.status);
      setSaveIndicator("saved");
      return true;
    } catch (e) {
      setSaveIndicator("error");
      mostrarToast("Falha ao salvar no servidor.", "erro");
      return false;
    }
  }

  /* ================================================================
     ENVIAR DISPOSITIVO
  ================================================================ */
  async function enviarDispositivo(disp) {
    try {
      const r = await fetch("/api/categorias/imprimir-nagios", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify(disp)
      });

      const dados = await r.json();

      if (!r.ok) {
        throw new Error(dados.message || dados.error || `HTTP ${r.status}`);
      }

      console.log("Resposta do servidor:", dados);
      mostrarToast("Dispositivo enviado: " + disp.ip, "sucesso");

    } catch (e) {
      console.error("Erro ao enviar dispositivo:", e);
      mostrarToast("Erro ao enviar dispositivo: " + e.message);
    }
  }

  function autoSalvar() {
    clearTimeout(saveTimer);
    setSaveIndicator("saving");
    saveTimer = setTimeout(() => salvarCategorias(CATEGORIAS), 1500);
  }

  function setSaveIndicator(estado) {
    const el = document.getElementById("saveIndicator");
    const tx = document.getElementById("saveIndicatorText");
    el.style.display = "flex";
    el.className = "save-indicator " + estado;
    tx.textContent = { saving:"Salvando…", saved:"Salvo ✓", error:"Erro ao salvar" }[estado];
    if (estado !== "saving") setTimeout(() => { el.style.display = "none"; }, 3000);
  }

  /* ================================================================
     CIDR / RANGE HELPERS
  ================================================================ */
  function ipParaNumero(ip) {
    return ip.split('.').reduce((acc, oct) => (acc << 8) + parseInt(oct), 0) >>> 0;
  }

  function ipPertencePool(ip, range) {
    if (!ip || !range) return false;
    // 1. CIDR: "172.17.1.0/24"
    if (range.includes('/')) {
      const [rede, bits] = range.split('/');
      const mascara = ~(2 ** (32 - parseInt(bits)) - 1) >>> 0;
      const ipNum = ipParaNumero(ip);
      const redeNum = ipParaNumero(rede);
      return (ipNum & mascara) === (redeNum & mascara);
    }
    const ultimoOcteto = parseInt(ip.split('.').pop(), 10);
    // 2. Wildcard com range: "*.2-10"
    const mRange = range.match(/^\*\.(\d+)-(\d+)$/);
    if (mRange) {
      return ultimoOcteto >= parseInt(mRange[1]) && ultimoOcteto <= parseInt(mRange[2]);
    }
    // 3. Wildcard com lista: "*.1,2,5"
    const mList = range.match(/^\*\.([\d,]+)$/);
    if (mList) {
      return mList[1].split(',').includes(String(ultimoOcteto));
    }
    // 4. Sufixo wildcard: "*.1" → qualquer IP terminado em .1
    if (range.startsWith('*.')) {
      return ip.endsWith(range.slice(1));
    }
    // 5. Prefixo wildcard: "172.17.*" → qualquer IP começando com 172.17.
    if (range.endsWith('.*')) {
      return ip.startsWith(range.slice(0, -2));
    }
    // 6. Range explícito: "172.17.1.1-172.17.1.254"
    if (range.includes('-')) {
      const [inicio, fim] = range.split('-');
      const ipNum = ipParaNumero(ip);
      return ipNum >= ipParaNumero(inicio) && ipNum <= ipParaNumero(fim);
    }
    return false;
  }

  /* ================================================================
     CLASSIFICAÇÃO (REGEX + EXCLUSÃO)
  ================================================================ */
  function tryRegex(pattern, value) {
    try { return new RegExp(pattern, "i").test(value); } catch { return false; }
  }

  function testaInclusao(cat, nome, desc, ip) {
    if (nome !== "" && cat.regexNome        && tryRegex(cat.regexNome,    nome)) return true;
    if (desc !== "" && cat.regexDescricao   && tryRegex(cat.regexDescricao, desc)) return true;
    if (ip   !== "" && cat.rangeIp          && ipPertencePool(ip, cat.rangeIp)) return true;
    return false;
  }

  function testaExclusao(cat, nome, desc, ip) {
    if (cat.nomeExcluir    && tryRegex(cat.nomeExcluir,    nome)) return true;
    if (cat.descExcluir    && tryRegex(cat.descExcluir,    desc)) return true;
    if (cat.ipExcluir      && ipPertencePool(ip, cat.ipExcluir)) return true;
    return false;
  }

  function classificar(d) {
    const nome = (d.nome      || "").toLowerCase().trim();
    const desc = (d.descricao || "").toLowerCase().trim();
    const ip   =  d.ip        || "";

    for (const cat of CATEGORIAS) {
      if (cat.key === "outros") continue;
      if (testaExclusao(cat, nome, desc, ip)) continue;
      if (cat.filtroUsuario) {
        const user = (d.usuario || "").toLowerCase().trim();
        const temUser = user && user !== "n/a" && user !== "null";
        if (cat.filtroUsuario === "com" && !temUser) continue;
        if (cat.filtroUsuario === "sem" && temUser) continue;
      }
      if (testaInclusao(cat, nome, desc, ip)) return cat.key;
    }
    return "outros";
  }

  /* ================================================================
     SELEÇÃO EM LOTE
  ================================================================ */
  function toggleModoSelecao(catKey) {
    modoSelecao = !modoSelecao;
    if (!modoSelecao) {
      selecionados.clear();
      ultimoClicado = null;
      document.getElementById("barraEnvio").style.display = "none";
    } else {
      document.getElementById("barraEnvio").style.display = "flex";
    }
    aplicarFiltros();
    atualizarBarraEnvio();
  }

  function atualizarBarraEnvio() {
    const count = selecionados.size;
    document.getElementById("barraEnvioCount").textContent = count;
    document.getElementById("barraEnvioTexto").textContent = count > 0
      ? `${count} dispositivo${count !== 1 ? "s" : ""} selecionado${count !== 1 ? "s" : ""}`
      : "Nenhum selecionado";
  }

  async function enviarSelecionados() {
    const ips = Array.from(selecionados);
    if (!ips.length) return;
    const lista = dispositivos.filter(d => ips.includes(d.ip));
    const btn = document.getElementById("btnEnviarSelecionados");
    btn.disabled = true;
    const total = lista.length;
    let enviados = 0, erros = 0;
    const barraTexto = document.getElementById("barraEnvioTexto");
    const barra = document.getElementById("barraEnvio");
    const barraCounters = document.getElementById("barraCounters");
    barra.style.borderTopColor = "";

    for (let i = 0; i < total; i++) {
      const disp = lista[i];
      const nome = disp.nome || disp.ip;
      try {
        const r = await fetch("/api/categorias/imprimir-nagios", {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify(disp)
        });
        if (r.ok) {
          enviados++;
          barraTexto.textContent = `⏳ ${i + 1}/${total} — ${nome} → ✅ OK`;
        } else {
          erros++;
          barraTexto.textContent = `⏳ ${i + 1}/${total} — ${nome} → ❌ Falha`;
        }
      } catch {
        erros++;
        barraTexto.textContent = `⏳ ${i + 1}/${total} — ${nome} → ❌ Erro`;
      }
      barraCounters.textContent = `✅ ${enviados}  ❌ ${erros}`;
      if (i < total - 1) await new Promise(r => setTimeout(r, 150));
    }

    if (erros === 0) {
      barraTexto.textContent = `✅ Todos os ${total} dispositivos enviados com sucesso!`;
      barra.style.borderTopColor = cssVar("--ok", "#6ef1a5");
    } else if (enviados === 0) {
      barraTexto.textContent = `❌ Nenhum enviado — ${erros} erro(s)`;
      barra.style.borderTopColor = cssVar("--bad", "#f14e6e");
    } else {
      barraTexto.textContent = `⚠️ ${enviados} enviado${enviados > 1 ? "s" : ""}, ${erros} falha${erros > 1 ? "s" : ""}`;
      barra.style.borderTopColor = cssVar("--warn", "#f0a500");
    }
    barraCounters.textContent = "";

    btn.disabled = false;
    modoSelecao = false;
    selecionados.clear();
    ultimoClicado = null;
    setTimeout(() => {
      barra.style.display = "none";
      aplicarFiltros();
    }, 3000);
  }

  /* ================================================================
     CONTEXT MENU
  ================================================================ */
  const ctxEl = document.getElementById("ctxMenu");

  function fecharCtx() {
    ctxEl.classList.remove("open");
    ctxEl.innerHTML = "";
  }

  // Fecha ao clicar fora, apertar Esc ou scrollar
  document.addEventListener("click",   e => { if (!ctxEl.contains(e.target)) fecharCtx(); });
  document.addEventListener("keydown",  e => { if (e.key === "Escape") fecharCtx(); });
  document.addEventListener("scroll",   fecharCtx, true);

  function abrirCtxMenu(e, disp) {
    e.preventDefault();
    e.stopPropagation();

    const sel = window.getSelection().toString().trim();
    if (!sel) return;

    const escaped = sel.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
    const preview = sel.length > 34 ? sel.slice(0, 34) + "…" : sel;

    /* ---- Constrói o menu do zero com elementos reais (sem innerHTML para events) ---- */
    ctxEl.innerHTML = "";

    // Bloco: preview do texto
    const previewDiv = document.createElement("div");
    previewDiv.className = "ctx-preview";
    previewDiv.innerHTML = `
        <div class="ctx-preview-label">Texto selecionado</div>
        <span class="ctx-preview-text" title="${sel}">${preview}</span>`;
    ctxEl.appendChild(previewDiv);

    // Bloco: ações rápidas
    const quickDiv = document.createElement("div");
    quickDiv.className = "ctx-quick";

    const btnCopiar = document.createElement("button");
    btnCopiar.className = "ctx-quick-btn";
    btnCopiar.textContent = "📋 Copiar";
    btnCopiar.addEventListener("click", e2 => {
      e2.stopPropagation();
      navigator.clipboard.writeText(sel);
      mostrarToast("Copiado!", "sucesso");
      fecharCtx();
    });

    const btnFiltrar = document.createElement("button");
    btnFiltrar.className = "ctx-quick-btn";
    btnFiltrar.textContent = "🔍 Filtrar";
    btnFiltrar.addEventListener("click", e2 => {
      e2.stopPropagation();
      document.getElementById("buscaInput").value = sel;
      termoBusca = sel;
      aplicarFiltros();
      fecharCtx();
    });

    quickDiv.appendChild(btnCopiar);
    quickDiv.appendChild(btnFiltrar);
    ctxEl.appendChild(quickDiv);

    // Bloco: label categorias
    const catsLabel = document.createElement("div");
    catsLabel.className = "ctx-cats-label";
    catsLabel.textContent = "📌 Adicionar regex à categoria";
    ctxEl.appendChild(catsLabel);

    // Lista de categorias
    const scroll = document.createElement("div");
    scroll.className = "ctx-cats-scroll";

    for (const cat of CATEGORIAS) {
      if (cat.key === "outros") continue;

      const row = document.createElement("div");
      row.className = "ctx-cat-row";

      // Linha clicável
      const line = document.createElement("div");
      line.className = "ctx-cat-line";
      line.style.setProperty("--ctx-cor", cat.cor);
      line.innerHTML = `
            <div class="ctx-cat-bullet" style="background:${cat.cor}"></div>
            <span class="ctx-cat-text">${cat.icon} ${cat.label.split("/")[0].trim()}</span>
            <span class="ctx-cat-arrow">▶</span>`;

      // Painel com botões Nome / Descrição
      const panel = document.createElement("div");
      panel.className = "ctx-cat-panel";
      panel.style.setProperty("--ctx-cor", cat.cor);
      panel.innerHTML = `<div class="ctx-panel-hint">"${escaped}" — adicionar em:</div>`;

      const btnsDiv = document.createElement("div");
      btnsDiv.className = "ctx-panel-btns";

      // Botão NOME
      const btnNome = document.createElement("button");
      btnNome.className = "ctx-campo-btn";
      btnNome.style.setProperty("--ctx-cor", cat.cor);
      btnNome.innerHTML = `🏷️ Nome<span class="campo-sub">regexNome</span>`;
      btnNome.addEventListener("click", e2 => {
        e2.stopPropagation();
        adicionarRegex(cat, "regexNome", escaped);
        fecharCtx();
      });

      // Botão DESCRIÇÃO
      const btnDesc = document.createElement("button");
      btnDesc.className = "ctx-campo-btn";
      btnDesc.style.setProperty("--ctx-cor", cat.cor);
      btnDesc.innerHTML = `📝 Descrição<span class="campo-sub">regexDescricao</span>`;
      btnDesc.addEventListener("click", e2 => {
        e2.stopPropagation();
        adicionarRegex(cat, "regexDescricao", escaped);
        fecharCtx();
      });

      // Botão EXCLUIR NOME
      const btnNomeEx = document.createElement("button");
      btnNomeEx.className = "ctx-campo-btn";
      btnNomeEx.style.setProperty("--ctx-cor", cat.cor);
      btnNomeEx.innerHTML = `🚫 Excluir Nome<span class="campo-sub">nomeExcluir</span>`;
      btnNomeEx.addEventListener("click", e2 => {
        e2.stopPropagation();
        adicionarRegex(cat, "nomeExcluir", escaped);
        fecharCtx();
      });

      // Botão EXCLUIR DESCRIÇÃO
      const btnDescEx = document.createElement("button");
      btnDescEx.className = "ctx-campo-btn";
      btnDescEx.style.setProperty("--ctx-cor", cat.cor);
      btnDescEx.innerHTML = `🚫 Excluir Desc.<span class="campo-sub">descExcluir</span>`;
      btnDescEx.addEventListener("click", e2 => {
        e2.stopPropagation();
        adicionarRegex(cat, "descExcluir", escaped);
        fecharCtx();
      });

      btnsDiv.append(btnNome, btnDesc, btnNomeEx, btnDescEx);
      panel.appendChild(btnsDiv);

      // Toggle ao clicar na linha
      line.addEventListener("click", e2 => {
        e2.stopPropagation();
        const jaAberto = line.classList.contains("aberto");

        // Fecha todos os outros
        scroll.querySelectorAll(".ctx-cat-line").forEach(l => l.classList.remove("aberto"));
        scroll.querySelectorAll(".ctx-cat-panel").forEach(p => p.classList.remove("aberto"));

        if (!jaAberto) {
          line.classList.add("aberto");
          panel.classList.add("aberto");
        }
      });

      row.appendChild(line);
      row.appendChild(panel);
      scroll.appendChild(row);
    }

    ctxEl.appendChild(scroll);

    // Posiciona e abre
    ctxEl.classList.add("open");
    ctxEl.style.left = e.clientX + "px";
    ctxEl.style.top  = e.clientY + "px";

    // Ajuste de borda da tela + scroll dinâmico
    requestAnimationFrame(() => {
      const r = ctxEl.getBoundingClientRect();
      if (r.right  > window.innerWidth  - 10) ctxEl.style.left = (e.clientX - r.width)  + "px";
      if (r.bottom > window.innerHeight - 10) ctxEl.style.top  = (e.clientY - r.height) + "px";

      const topPx = parseInt(ctxEl.style.top) || 0;
      const headerH = (ctxEl.querySelector(".ctx-preview")?.offsetHeight || 0)
                    + (ctxEl.querySelector(".ctx-quick")?.offsetHeight || 0)
                    + (ctxEl.querySelector(".ctx-cats-label")?.offsetHeight || 0);
      const scroll = ctxEl.querySelector(".ctx-cats-scroll");
      const maxH = window.innerHeight - topPx - headerH - 25;
      scroll.style.maxHeight = Math.max(100, maxH) + "px";
    });
  }

  function adicionarRegex(cat, campo, escaped) {
    const alvo = CATEGORIAS.find(c => c.key === cat.key);
    if (!alvo) return;
    const atual = alvo[campo] || "";
    const partes = atual ? atual.split("|") : [];
    if (!partes.includes(escaped)) {
      alvo[campo] = partes.concat(escaped).join("|");
    }
    autoSalvar();
    classificados = false;
    aplicarFiltros();
    const nomeCampo = campo === "regexNome"     ? "Nome" :
                      campo === "regexDescricao" ? "Descrição" :
                      campo === "nomeExcluir"    ? "Excluir Nome" : "Excluir Desc.";
    mostrarToast(`"${escaped}" → ${nomeCampo} → ${cat.label.split("/")[0]}`, "sucesso");
  }

  /* ================================================================
     MODAL CONFIG
  ================================================================ */
  function renderConfigModal() {
    const cont = document.getElementById("categoriasConfig");
    cont.innerHTML = "";
    for (const cat of CATEGORIAS) {
      const draggable = cat.key !== "outros";
      const item = document.createElement("div");
      item.className = "categoria-item" + (draggable ? " draggable" : "");
      item.dataset.key = cat.key;
      item.draggable = draggable;
      item.innerHTML = `
        <div class="categoria-item-header">
            <span class="drag-handle" ${draggable ? "" : 'style="visibility:hidden"'}>⠿</span>
            <input class="cat-icon-input"  type="text"  value="${cat.icon}"  maxlength="2" title="Emoji">
            <input class="cat-label-input" type="text"  value="${cat.label}" placeholder="Nome">
            <input type="color" class="cat-color-input" value="${cat.cor}">
            ${cat.key !== "outros" ? `<button class="cat-delete-btn" title="Excluir">🗑️</button>` : ""}
        </div>
        <div class="form-row">
            <div class="form-group">
                <label>Regex — Nome</label>
                <input type="text" class="cat-regex-nome" value="${cat.regexNome||""}" placeholder="sw-|switch|router">
                <span class="form-hint">Padrões separados por |</span>
            </div>
            <div class="form-group">
                <label>Regex — Descrição</label>
                <input type="text" class="cat-regex-desc" value="${cat.regexDescricao||""}" placeholder="cisco|windows">
                <span class="form-hint">Padrões separados por |</span>
            </div>
        </div>
        <div class="form-group" style="margin-top:10px">
            <label>Pool / Range IP (CIDR)</label>
            <input type="text" class="cat-range-ip" value="${cat.rangeIp||""}" placeholder="172.17.1.0/24, 172.17.1.1-172.17.1.254 ou *.1">
            <span class="form-hint">CIDR (172.17.1.0/24), range (172.17.1.1-172.17.1.254) ou wildcard (*.1, 172.17.*)</span>
        </div>
        <div class="form-row" style="margin-top:10px">
            <div class="form-group">
                <label>Excluir — Nome (regex)</label>
                <input type="text" class="cat-nome-excluir" value="${cat.nomeExcluir||""}" placeholder="ap-|wifi|switch">
                <span class="form-hint">Dispositivos com nome que correspondem a este regex serão ignorados</span>
            </div>
            <div class="form-group">
                <label>Excluir — Descrição (regex)</label>
                <input type="text" class="cat-desc-excluir" value="${cat.descExcluir||""}" placeholder="mikrotik|access point">
                <span class="form-hint">Dispositivos com descrição correspondente serão ignorados</span>
            </div>
        </div>
        <div class="form-group" style="margin-top:8px">
            <label>Excluir — Pool / Range IP</label>
            <input type="text" class="cat-ip-excluir" value="${cat.ipExcluir||""}" placeholder="172.17.1.0/24, *.1-10, 172.17.1.1-172.17.1.254">
            <span class="form-hint">CIDR, range ou wildcard — IPs nesta faixa serão ignorados</span>
        </div>
        <label class="cat-user-req" style="display:flex;align-items:center;gap:7px;margin-top:10px;font-size:.84rem;font-weight:600;color:var(--ink, #dde3f0)">
            <span>🧑‍💼 Usuário:</span>
            <select class="cat-filtro-usuario" style="background:var(--track, #1e2333);border:1px solid var(--line, #2a2f45);border-radius:5px;padding:4px 8px;color:var(--ink, #dde3f0);font-family:var(--sans, 'Nunito', sans-serif);font-size:.82rem;font-weight:600">
                <option value="" ${cat.filtroUsuario === "" ? "selected" : ""}>Qualquer um</option>
                <option value="com" ${cat.filtroUsuario === "com" ? "selected" : ""}>Com usuário</option>
                <option value="sem" ${cat.filtroUsuario === "sem" ? "selected" : ""}>Sem usuário</option>
            </select>
        </label>`;
      const del = item.querySelector(".cat-delete-btn");
      if (del) del.addEventListener("click", () => {
        if (confirm(`Excluir "${cat.label}"?`)) item.remove();
      });
      cont.appendChild(item);
    }
    // Drag & drop events
    cont.querySelectorAll(".draggable").forEach(el => {
      el.addEventListener("dragstart", function (e) {
        e.dataTransfer.effectAllowed = "move";
        e.dataTransfer.setData("text/plain", Array.from(cont.children).indexOf(this));
        this.classList.add("dragging");
      });
      el.addEventListener("dragend", function () {
        this.classList.remove("dragging");
        cont.querySelectorAll(".drag-over").forEach(c => c.classList.remove("drag-over"));
      });
      el.addEventListener("dragover", function (e) {
        e.preventDefault();
        e.dataTransfer.dropEffect = "move";
        this.classList.add("drag-over");
      });
      el.addEventListener("dragleave", function () {
        this.classList.remove("drag-over");
      });
      el.addEventListener("drop", function (e) {
        e.preventDefault();
        this.classList.remove("drag-over");
        const fromIdx = parseInt(e.dataTransfer.getData("text/plain"));
        const toIdx = Array.from(cont.children).indexOf(this);
        if (fromIdx !== toIdx) {
          const items = Array.from(cont.children);
          const ref = toIdx > fromIdx ? items[toIdx].nextSibling : items[toIdx];
          cont.insertBefore(items[fromIdx], ref);
        }
      });
    });
  }

  function abrirModal()  { renderConfigModal(); document.getElementById("configModal").classList.add("ativo"); }
  function fecharModal() { document.getElementById("configModal").classList.remove("ativo"); }

  async function salvarConfiguracoes() {
    const novas = [];
    document.querySelectorAll(".categoria-item").forEach(item => {
      const label = item.querySelector(".cat-label-input").value.trim();
      if (!label) return;
      novas.push({
        key:            item.dataset.key,
        label,
        icon:           item.querySelector(".cat-icon-input").value.trim() || "📦",
        cor:            item.querySelector(".cat-color-input").value,
        regexNome:      item.querySelector(".cat-regex-nome").value.trim(),
        regexDescricao: item.querySelector(".cat-regex-desc").value.trim(),
        rangeIp:        item.querySelector(".cat-range-ip").value.trim(),
        nomeExcluir:    item.querySelector(".cat-nome-excluir").value.trim(),
        descExcluir:    item.querySelector(".cat-desc-excluir").value.trim(),
        ipExcluir:      item.querySelector(".cat-ip-excluir").value.trim(),
        filtroUsuario:  item.querySelector(".cat-filtro-usuario").value
      });
    });
    if (!novas.find(c => c.key === "outros"))
      novas.push({ key:"outros", label:"Outros", icon:"📦", cor:"#8899aa", regexNome:"", regexDescricao:"", rangeIp:"",
        nomeExcluir:"", descExcluir:"", ipExcluir:"", filtroUsuario:"" });

    const ok = await salvarCategorias(novas);
    if (ok) {
      CATEGORIAS = novas;
      fecharModal();
      reconstruirFiltros();
      classificados = false;
      aplicarFiltros();
      mostrarToast("Categorias salvas!", "sucesso");
    }
  }

  /* ================================================================
     FILTROS DE DATA
  ================================================================ */
  const DIAS_RECENTES = 3;

  function ehRecente(d) {
    if (!d.ultimaVarredura) return false;
    const partes = d.ultimaVarredura.split("-");
    if (partes.length !== 3) return false;
    const dataDisp = new Date(+partes[0], +partes[1] - 1, +partes[2]);
    const agora = new Date();
    const corte = new Date(agora.getFullYear(), agora.getMonth(), agora.getDate() - DIAS_RECENTES);
    return dataDisp >= corte;
  }

  function toggleAntigos(btn) {
    mostrarAntigos = !mostrarAntigos;
    btn.classList.toggle("ativo", mostrarAntigos);
    aplicarFiltros();
  }

  /* ================================================================
     FILTROS
  ================================================================ */
  function reconstruirFiltros() {
    const row = document.getElementById("filtro-btn-row");
    row.querySelectorAll(".filtro-btn:not([data-cat='todos']):not([data-cat='antigos'])").forEach(b => b.remove());
    for (const cat of CATEGORIAS) {
      const btn = document.createElement("button");
      btn.className = "filtro-btn";
      btn.dataset.cat = cat.key;
      btn.textContent = cat.icon + " " + cat.label.split("/")[0].trim();
      btn.onclick = function() { filtrarCategoria(cat.key, this); };
      row.appendChild(btn);
    }
  }

  function filtrarCategoria(cat, btn) {
    categoriaAtiva = cat;
    mostrarAntigos = false;
    document.querySelectorAll(".filtro-btn").forEach(b => b.classList.remove("ativo"));
    if (btn) btn.classList.add("ativo");
    aplicarFiltros();
  }

  function classificarTodos() {
    for (const d of dispositivos) d._cat = classificar(d);
    classificados = true;
  }

  function aplicarFiltros() {
    if (!classificados) classificarTodos();
    let lista = dispositivos;
    if (!mostrarAntigos) {
      lista = lista.filter(d => ehRecente(d));
    }
    if (termoBusca) {
      const t = termoBusca.toLowerCase();
      lista = lista.filter(d =>
              [d.cidadeNome, d.ip, d.nome, d.descricao, d.usuario, d.ultimaVarredura]
                      .some(v => (v||"").toLowerCase().includes(t)));
    }
    renderTudo(lista);
    renderGraficos(lista);
  }

  /* ================================================================
     RENDER
  ================================================================ */
  const MAX_POR_CATEGORIA = 200;

  function renderTudo(lista) {
    const porCat = {};
    for (const cat of CATEGORIAS) porCat[cat.key] = [];
    for (const d of lista) porCat[d._cat || "outros"].push(d);

    // Resumo cards
    const resumo = document.getElementById("resumoGrid");
    resumo.innerHTML = "";
    let total = 0;
    let cardIdx = 0;
    for (const cat of CATEGORIAS) {
      const qtd = porCat[cat.key].length;
      if (!qtd) continue;
      total += qtd;
      cardIdx++;
      const card = document.createElement("div");
      card.className = "resumo-card";
      card.style.setProperty("--cor-cat", cat.cor);
      card.innerHTML = `
            <div class="rc-top">
                <span class="rc-icon">${cat.icon}</span>
                <span class="rc-order">${cardIdx}</span>
            </div>
            <span class="rc-label">${cat.label.split("/")[0].trim()}</span>
            <span class="rc-num">${qtd}</span>`;
      card.onclick = () => {
        const btn = document.querySelector(`.filtro-btn[data-cat="${cat.key}"]`);
        filtrarCategoria(cat.key, btn);
      };
      resumo.appendChild(card);
    }
    document.getElementById("totalNum").textContent = total;

    // Seções
    const cont = document.getElementById("categoriasContainer");
    cont.innerHTML = "";
    for (const cat of CATEGORIAS) {
      const dispList = porCat[cat.key];
      if (!dispList.length) continue;
      if (categoriaAtiva !== "todos" && categoriaAtiva !== cat.key) continue;

      const totalNaCategoria = dispList.length;
      const limite = Math.min(limitesExibicao[cat.key] || MAX_POR_CATEGORIA, totalNaCategoria);
      const limitados = dispList.slice(0, limite);
      const rows = limitados.map(d => {
        const dispJson = JSON.stringify(d).replace(/'/g, "&#39;");
        const sel = modoSelecao ? `<input type="checkbox" class="row-cb" data-ip="${d.ip}" ${selecionados.has(d.ip)?"checked":""}>` : "";
        return `
        <tr>
            <td>${sel}<span class="gear-icon" data-dispositivo='${dispJson}' title="Adicionar no Nagios">⚙️</span></td>
            <td><a target="_blank" href="unidade/${d.cidadeNome}"><span class="nome-disp">${d.cidadeNome||"—"}</span></a></td>
            <td><span class="ip-badge">${d.ip||"—"}</span></td>
            <td><span class="nome-disp">${d.nome||"—"}</span></td>
            <td><span class="desc-text" title="${(d.descricao||"").replace(/"/g,"&quot;")}">${d.descricao||"—"}</span></td>
            <td><span class="user-text">${d.usuario||"—"}</span></td>
            <td><span class="user-text">${d.ultimaVarredura||"—"}</span></td>
        </tr>`;
      }).join("") +
        (totalNaCategoria > limite
          ? `<tr class="tr-mais"><td colspan="7">Mostrando ${limite} de ${totalNaCategoria} dispositivos nesta categoria<button class="btn-carregar-mais" data-cat="${cat.key}">+ Carregar mais 200</button></td></tr>`
          : "");

      const sec = document.createElement("div");
      sec.className = "categoria-section";
      sec.innerHTML = `
        <div class="categoria-header">
            <div class="cat-dot" style="background:${cat.cor}"></div>
            <span style="font-size:1.1rem">${cat.icon}</span>
            <h2>${cat.label}</h2>
            <span class="cat-count" style="color:${cat.cor};background:color-mix(in srgb,${cat.cor} 14%,transparent)">${dispList.length}</span>
            <button class="btn-selecionar" data-cat="${cat.key}" title="Selecionar dispositivos">☐</button>
        </div>
        <div class="tabela-wrap">
            <table class="tabela-categoria">
                <thead><tr>
                    <th></th><th>Cidade</th><th>IP</th><th>Dispositivo</th>
                    <th>Descrição</th><th>Usuário</th><th>Last Check</th>
                </tr></thead>
                <tbody>${rows}</tbody>
            </table>
        </div>`;

      // contextmenu nas linhas visiveis (ignora .tr-mais)
      sec.querySelectorAll("tbody tr:not(.tr-mais)").forEach((tr, idx) => {
        tr.addEventListener("contextmenu", ev => abrirCtxMenu(ev, limitados[idx]));
      });
      cont.appendChild(sec);
    }
  }

  /* ================================================================
     GRÁFICOS
  ================================================================ */
  function renderGraficos(lista) {
    ultimaListaGraficos = lista;
    if (!CATEGORIAS.length) return;
    const porCat = {};
    for (const cat of CATEGORIAS) porCat[cat.key] = 0;
    for (const d of lista) porCat[classificar(d)]++;

    const visiveis = CATEGORIAS.filter(c => porCat[c.key] > 0);
    const tt = { backgroundColor: cssVar("--surface", "#1e2333"),
                 borderColor:     cssVar("--line", "#2a2f45"),
                 textStyle:       { color: cssVar("--ink", "#dde3f0") } };

    const pizzaEl = document.getElementById("chartPizza");
    if (!pizzaEl._ec) pizzaEl._ec = echarts.init(pizzaEl, null, { backgroundColor:"transparent" });
    pizzaEl._ec.setOption({
      tooltip: { trigger:"item", formatter:"{b}: {c} ({d}%)", ...tt },
      legend:  { show: false },
      series:  [{ type:"pie", radius:["38%","70%"], center:["50%","50%"],
        data: visiveis.map(c => ({ value:porCat[c.key], name:c.icon, itemStyle:{ color:c.cor } })),
        label: { color: cssVar("--ink", "#dde3f0"), fontSize:18 },
        labelLine: { lineStyle:{ color: cssVar("--line", "#2a2f45") } },
        emphasis: { itemStyle:{ shadowBlur:16, shadowColor: hexParaRgba(cssVar("--accent", "#00adb5"), .4) } }
      }]
    }, true);

    const barEl = document.getElementById("chartBarras");
    if (!barEl._ec) barEl._ec = echarts.init(barEl, null, { backgroundColor:"transparent" });
    barEl._ec.setOption({
      tooltip: { trigger:"axis", ...tt },
      grid:    { left:130, right:30, top:8, bottom:8 },
      xAxis:   { type:"value", axisLabel:{ color: cssVar("--mute", "#7a8299") }, splitLine:{ lineStyle:{ color: cssVar("--line", "#2a2f45") } }, axisLine:{ show:false } },
      yAxis:   { type:"category", data: visiveis.map(c => c.label.split("/")[0].trim()), axisLabel:{ color: cssVar("--ink", "#dde3f0"), fontSize:12 }, axisLine:{ show:false }, axisTick:{ show:false } },
      series:  [{ type:"bar", barMaxWidth:30,
        data: visiveis.map(c => ({ value:porCat[c.key], itemStyle:{ color:c.cor, borderRadius:[0,5,5,0] } })),
        label:{ show:true, position:"right", color: cssVar("--ink", "#dde3f0"), fontSize:12, fontWeight:600 }
      }]
    }, true);
  }

  /* ================================================================
     TOAST
  ================================================================ */
  function mostrarToast(msg, tipo = "info") {
    const t = document.createElement("div");
    t.className = `toast ${tipo}`;
    t.textContent = msg;
    document.body.appendChild(t);
    setTimeout(() => {
      t.style.transition = "opacity .25s";
      t.style.opacity = "0";
      setTimeout(() => t.remove(), 500);
    }, 3200);
  }

  /* ================================================================
     INIT
  ================================================================ */
  document.addEventListener("DOMContentLoaded", async () => {
    const ld = document.createElement("div");
    ld.className = "loading-overlay";
    ld.innerHTML = `<div class="spinner"></div> Carregando categorias…`;
    document.body.appendChild(ld);

    CATEGORIAS = await carregarCategorias();
    ld.remove();

    const ipList = [...new Set(dispositivos.map(d => d.ip).filter(Boolean))].sort();

    const buscaEl   = document.getElementById("buscaInput");
    const dropEl    = document.getElementById("ipDropdown");
    let dropIndex   = -1;
    let dropItems   = [];

    function fecharDrop() {
      dropEl.classList.remove("aberto");
      dropEl.innerHTML = "";
      dropIndex = -1;
      dropItems = [];
    }

    function abrirDrop(termo) {
      const t = termo.toLowerCase();
      if (!t) { fecharDrop(); return; }

      // Filtra IPs do cache (evita percorrer 10k dispositivos)
      const ipsUnicos = ipList.filter(ip => ip.includes(t)).slice(0, 40);

      if (!ipsUnicos.length) { fecharDrop(); return; }

      dropEl.innerHTML = "";
      dropItems = ipsUnicos;
      dropIndex = -1;

      ipsUnicos.forEach((ip, i) => {
        const div = document.createElement("div");
        div.className = "ip-drop-item";
        const idx = ip.toLowerCase().indexOf(t);
        div.innerHTML = ip.slice(0, idx)
                + `<span>${ip.slice(idx, idx + t.length)}</span>`
                + ip.slice(idx + t.length);
        div.addEventListener("mousedown", e => {
          e.preventDefault();
          selecionarIp(ip);
        });
        dropEl.appendChild(div);
      });

      if (ipsUnicos.length >= 40) {
        const info = document.createElement("div");
        info.className = "ip-drop-count";
        info.textContent = `Mostrando 40 de ${ipList.length} IPs disponíveis`;
        dropEl.appendChild(info);
      }

      dropEl.classList.add("aberto");
    }

    function selecionarIp(ip) {
      buscaEl.value = ip;
      termoBusca = ip;
      fecharDrop();
      aplicarFiltros();
    }

    function highlightDrop(dir) {
      const items = dropEl.querySelectorAll(".ip-drop-item");
      if (!items.length) return;
      items[dropIndex]?.classList.remove("selected");
      dropIndex = (dropIndex + dir + items.length) % items.length;
      items[dropIndex].classList.add("selected");
      items[dropIndex].scrollIntoView({ block: "nearest" });
    }

    const aplicarFiltrosDebounced = debounce((termo) => {
      termoBusca = termo;
      aplicarFiltros();
    }, 300);

    const abrirDropDebounced = debounce((termo) => {
      abrirDrop(termo);
    }, 200);

    buscaEl.addEventListener("input", function () {
      const val = this.value.trim();
      abrirDropDebounced(val);
      aplicarFiltrosDebounced(val);
    });

    buscaEl.addEventListener("keydown", function (e) {
      if (e.key === "ArrowDown") { e.preventDefault(); highlightDrop(1); return; }
      if (e.key === "ArrowUp")   { e.preventDefault(); highlightDrop(-1); return; }
      if (e.key === "Escape")    { fecharDrop(); return; }
      if (e.key === "Enter") {
        e.preventDefault();
        const sel = dropEl.querySelector(".ip-drop-item.selected");
        if (sel) {
          // Tem item selecionado no dropdown → usa ele
          const ip = dropItems[dropIndex];
          selecionarIp(ip);
        } else {
          // Busca livre pelo que foi digitado
          termoBusca = this.value.trim();
          fecharDrop();
          aplicarFiltros();
        }
      }
    });

    buscaEl.addEventListener("blur", () => setTimeout(fecharDrop, 150));

    document.addEventListener("keydown", e => {
      if (e.key === "Escape") { fecharDrop(); }
    });

    document.getElementById("settingsBtn").addEventListener("click", abrirModal);
    document.getElementById("modalClose").addEventListener("click", fecharModal);
    document.getElementById("cancelBtn").addEventListener("click", fecharModal);
    document.getElementById("saveBtn").addEventListener("click", salvarConfiguracoes);
    document.getElementById("configModal").addEventListener("click", function(e) {
      if (e.target === this) fecharModal();
    });
    document.getElementById("categoriasContainer").addEventListener("click", function (e) {
      const loadBtn = e.target.closest(".btn-carregar-mais");
      if (loadBtn) {
        const cat = loadBtn.dataset.cat;
        limitesExibicao[cat] = (limitesExibicao[cat] || MAX_POR_CATEGORIA) + MAX_POR_CATEGORIA;
        aplicarFiltros();
        return;
      }
      const selBtn = e.target.closest(".btn-selecionar");
      if (selBtn) {
        e.stopPropagation();
        toggleModoSelecao(selBtn.dataset.cat);
        return;
      }
      const cb = e.target.closest(".row-cb");
      if (cb) {
        if (e.shiftKey && ultimoClicado) {
          const cbs = Array.from(document.querySelectorAll(".row-cb"));
          const start = cbs.indexOf(ultimoClicado);
          const end = cbs.indexOf(cb);
          if (start >= 0 && end >= 0) {
            const [from, to] = start < end ? [start, end] : [end, start];
            for (let i = from; i <= to; i++) {
              cbs[i].checked = cb.checked;
              if (cb.checked) selecionados.add(cbs[i].dataset.ip);
              else selecionados.delete(cbs[i].dataset.ip);
            }
          }
        } else {
          if (cb.checked) selecionados.add(cb.dataset.ip);
          else selecionados.delete(cb.dataset.ip);
        }
        ultimoClicado = cb;
        atualizarBarraEnvio();
        return;
      }
      const gear = e.target.closest(".gear-icon");
      if (gear) {
        try {
          const disp = JSON.parse(gear.dataset.dispositivo);
          const msg = `Tem certeza que deseja enviar este dispositivo (${disp.nome || disp.ip}) para cadastro no Nagios?\n\nEle passará a ser checado pelo processo do Nagios.`;
          if (confirm(msg)) {
            enviarDispositivo(disp);
          }
        } catch (err) {
          console.error("Erro ao parsear dispositivo do dataset", err);
        }
      }
    });
    document.getElementById("addCategoryBtn").addEventListener("click", () => {
      CATEGORIAS.push({ key:"cat_"+Date.now(), label:"Nova Categoria", icon:"📌", cor:"#00adb5", regexNome:"", regexDescricao:"", rangeIp:"",
        nomeExcluir:"", descExcluir:"", ipExcluir:"", filtroUsuario:"" });
      renderConfigModal();
    });
    document.getElementById("btnEnviarSelecionados").addEventListener("click", enviarSelecionados);
    document.getElementById("btnCancelarSelecao").addEventListener("click", () => {
      modoSelecao = false;
      selecionados.clear();
      ultimoClicado = null;
      aplicarFiltros();
      document.getElementById("barraEnvio").style.display = "none";
    });
    document.getElementById("modalInfoBtn").addEventListener("click", () => {
      document.getElementById("categoriasConfig").style.display = "none";
      document.getElementById("addCategoryBtn").style.display = "none";
      document.getElementById("configActions").style.display = "none";
      document.getElementById("regexHelp").style.display = "block";
      document.getElementById("modalTitle").textContent = "❓ Ajuda — Regras de Classificação";
    });
    document.getElementById("helpVoltarBtn").addEventListener("click", () => {
      document.getElementById("categoriasConfig").style.display = "";
      document.getElementById("addCategoryBtn").style.display = "";
      document.getElementById("configActions").style.display = "";
      document.getElementById("regexHelp").style.display = "none";
      document.getElementById("modalTitle").textContent = "⚙️ Gerenciar Categorias";
    });
    window.addEventListener("resize", () => {
      ["chartPizza","chartBarras"].forEach(id => {
        const el = document.getElementById(id);
        if (el && el._ec) el._ec.resize();
      });
    });

    /* Re-render dos gráficos ao trocar o tema (toggle manual e preferência do sistema) */
    const retemaGraficos = () => { if (CATEGORIAS.length) renderGraficos(ultimaListaGraficos); };
    new MutationObserver(retemaGraficos)
      .observe(document.documentElement, { attributes: true, attributeFilter: ["data-theme"] });
    if (window.matchMedia) {
      const mq = window.matchMedia("(prefers-color-scheme: dark)");
      if (mq.addEventListener) mq.addEventListener("change", retemaGraficos);
    }

    reconstruirFiltros();
    aplicarFiltros();
  });