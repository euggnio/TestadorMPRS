
    import {
        LeafletMap,
        TileLayer,
        Marker,
        Circle,
        DefaultIcon,
        Polyline

    } from 'leaflet';
    import { Cidade } from './cidade.js';

    console.log("Leaflet carregado!");

    // ==========================================
    // INICIALIZAÇÃO DO MAPA
    // ==========================================

    const map = new LeafletMap('map')
        .setView([-30.0346, -51.2177], 7);

    // Camada OpenStreetMap
    const tiles = new TileLayer(
        'https://tile.openstreetmap.org/{z}/{x}/{y}.png',
        {
            maxZoom: 19,
            attribution: '&copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a>'
        }
    );

    tiles.addTo(map);


    // ==========================================
    // CONTROLE DO PAINEL E ABAS
    // ==========================================

    const painel = document.getElementById('painel-host');
    const conteudo = document.getElementById('conteudo-host');
    const overlay = document.getElementById('painel-overlay');
    const fechar = document.getElementById('fechar-painel');

    let cidadeAtual = null;

    function selecionarAba(abaId) {
        const abas = ['resumo', 'quedas', 'dispositivos'];

        for (const id of abas) {
            const el = conteudo.querySelector(`#${id}`);
            if (el) {
                el.style.display = id === abaId ? 'block' : 'none';
            }
        }
    }

    function vincularEventosAbas() {
        const btnResumo = conteudo.querySelector('[data-aba="resumo"]');
        const btnQuedas = conteudo.querySelector('[data-aba="quedas"]');
        const btnDispositivos = conteudo.querySelector('[data-aba="dispositivos"]');

        if (btnResumo) {
            btnResumo.addEventListener('click', (event) => {
                event.stopPropagation();
                selecionarAba('resumo');
            });
        }

        if (btnQuedas) {
            btnQuedas.addEventListener('click', (event) => {
                event.stopPropagation();
                selecionarAba('quedas');
                carregarQuedas();
            });
        }

        if (btnDispositivos) {
            btnDispositivos.addEventListener('click', (event) => {
                event.stopPropagation();
                selecionarAba('dispositivos');
            });
        }
    }

    // ==========================================
    // FORMATAÇÃO DE QUEDAS
    // ==========================================

    function formatarDataQueda(iso) {
        if (!iso) return 'N/A';
        const partes = iso.split('T');
        if (partes.length < 2) return iso;
        const [ano, mes, dia] = partes[0].split('-');
        const hora = partes[1].slice(0, 5);
        return `${dia}/${mes}/${ano} ${hora}`;
    }

    function formatarTempoFora(tempo) {
        if (tempo == null) return 'N/A';

        let segundos;
        if (typeof tempo === 'string' && tempo.startsWith('PT')) {
            const horas = tempo.match(/(\d+)H/);
            const minutos = tempo.match(/(\d+)M/);
            const segs = tempo.match(/(\d+)S/);
            segundos = (horas ? +horas[1] * 3600 : 0)
                     + (minutos ? +minutos[1] * 60 : 0)
                     + (segs ? +segs[1] : 0);
        } else {
            segundos = Number(tempo);
        }

        if (!Number.isFinite(segundos)) return 'N/A';
        if (segundos === 0) return 'DOWN';

        const s = Math.floor(segundos);
        const horas = Math.floor(s / 3600);
        const minutos = Math.floor((s - horas * 3600) / 60);
        if (horas > 0) return `${horas}h ${minutos}min`;
        if (minutos > 0) return `${minutos}min`;
        return `${s}s`;
    }

    // ==========================================
    // CARREGAMENTO DAS QUEDAS DA CIDADE
    // ==========================================
    async function carregarQuedas() {
        const corpo = conteudo.querySelector('#quedas-corpo');
        const total = conteudo.querySelector('#quedas-total');

        if (!corpo || !cidadeAtual) return;

        corpo.innerHTML = '<tr><td colspan="5">Carregando...</td></tr>';
        if (total) total.textContent = 'Total: ...';

        try {
            const resposta = await fetch(urlQuedasCidade, {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify({ nome: cidadeAtual.nome })
            });

            if (!resposta.ok) {
                throw new Error('HTTP ' + resposta.status);
            }

            const quedas = await resposta.json();

            if (total) {
                total.textContent = `Total: ${quedas.length} ${quedas.length === 1 ? 'queda' : 'quedas'}`;
            }

            if (!Array.isArray(quedas) || quedas.length === 0) {
                corpo.innerHTML = '<tr><td colspan="5">Nenhuma queda registrada para esta cidade.</td></tr>';
                return;
            }

            corpo.innerHTML = quedas.map((queda) => `
                <tr>
                    <td>${formatarDataQueda(queda.data)}</td>
                    <td>${queda.descricao ?? 'N/A'}</td>
                    <td>${queda.categoria ?? 'N/A'}</td>
                    <td>${formatarTempoFora(queda.tempoFora)}</td>
                    <td>${queda.faltaDeLuz ? 'Sim' : 'Não'}</td>
                </tr>
            `).join('');

        } catch (erro) {
            console.error('Erro ao carregar quedas:', erro);
            corpo.innerHTML = '<tr><td colspan="5">Erro ao carregar as quedas. Tente novamente.</td></tr>';
            if (total) total.textContent = 'Total: -';
        }
    }

    // ==========================================
    // FILTRO DE CIDADES (campo #busca)
    // ==========================================
    let ultimaAbertaPorFiltro = null;
    let visiveisAtuais = [];

    function normalizarTexto(texto) {
        return (texto ?? '')
            .toString()
            .normalize('NFD')
            .replace(/[\u0300-\u036f]/g, '')
            .toLowerCase();
    }

    function aplicarFiltro() {
        const input = document.getElementById('busca');
        const termo = normalizarTexto(input ? input.value : '').trim();

        const visiveis = [];

        for (const item of marcadores) {
            const nome = normalizarTexto(item.cidade.nome);
            const ip = normalizarTexto(item.cidade.ip);

            const casa = termo === ''
                || nome.includes(termo)
                || ip.includes(termo);

            if (casa) {
                if (!map.hasLayer(item.marker)) {
                    item.marker.addTo(map);
                }
                visiveis.push(item);
            } else {
                if (map.hasLayer(item.marker)) {
                    map.removeLayer(item.marker);
                }
            }
        }

        visiveisAtuais = visiveis;

        if (cidadeAtual) {
            const aindaVisivel = visiveis.some((item) => item.cidade === cidadeAtual);

            if (!aindaVisivel) {
                fecharPainel();
                cidadeAtual = null;
                ultimaAbertaPorFiltro = null;
            }
        }
    }

    function abrirUnicaVisivel() {
        if (visiveisAtuais.length !== 1) return;

        const unica = visiveisAtuais[0];

        if (ultimaAbertaPorFiltro === unica.cidade
                && painel.classList.contains('aberto')) {
            return;
        }

        ultimaAbertaPorFiltro = unica.cidade;
        cidadeAtual = unica.cidade;
        abrirPainel(unica.divHost);
    }

    const inputBusca = document.getElementById('busca');
    if (inputBusca) {
        inputBusca.addEventListener('input', aplicarFiltro);
        inputBusca.addEventListener('click', (event) => event.stopPropagation());
        inputBusca.addEventListener('keydown', (event) => {
            if (event.key === 'Enter') {
                event.preventDefault();
                abrirUnicaVisivel();
            }
        });
    }

    // Abrir painel
    function abrirPainel(html) {

        console.log("Abrindo painel!");

        conteudo.innerHTML = html;
        vincularEventosAbas();
        selecionarAba('resumo');

        painel.classList.add('aberto');
        overlay.classList.add('aberto');

    }

    // Fechar painel
    function fecharPainel() {
        painel.classList.remove('aberto');
        overlay.classList.remove('aberto');
    }


    // Botão X
    fechar.addEventListener('click', (event) => {
        event.stopPropagation();
        fecharPainel();
    });

    // Clique fora do painel
    overlay.addEventListener('click', () => {
        fecharPainel();
    });


    // ==========================================
    // MARCADORES DAS CIDADES
    // ==========================================
    window.onload = async function() {
        console.log("Página carregada!");
        await pegarDadosSnmp();
        inicializarMarcadores();
        console.log('Marcadores carregados!');
        atualizarMarcadores();


    };
    let dadosSnmp;
    async function pegarDadosSnmp() {
        try {
            const resposta = await fetch("snmpWan");

            if (!resposta.ok) {
                throw new Error(`HTTP ${resposta.status}`);
            }

            dadosSnmp = await resposta.json();

            console.log("SNMP carregado:", dadosSnmp);

        } catch (erro) {
            console.error("Erro:", erro);
            dadosSnmp = [];
        }
    }



    function buscarSnmpPorIP(ip) {
        return dadosSnmp.find(item => item.ip === ip);
    }

    const marcadores = new Map();

    function inicializarMarcadores(){
        for (let i = 0; i < cidades.length; i++) {
            const cidade = new Cidade(cidades[i],buscarSnmpPorIP(cidades[i].ip));
            console.log(cidade);

            const marker = new Marker(
                [cidade.latitude, cidade.longitude],
                {
                    title: cidade.nome,
                    alt: cidade.nome,
                    keyboard: true,
                    zIndexOffset: 100
                }
            );
            marker.addTo(map);
            marcadores.set(cidades[i].ip,{ marker, cidade, painel: cidade.painel() });

            marker.on('click', (event) => {

                console.log("Marcador clicado:", cidade.nome);
                console.log(marcadores);

                cidadeAtual = cidade;
                abrirPainel(cidade.painel());

            });


            // ==========================================
            // TOOLTIP
            // ==========================================

            marker.bindTooltip(cidade.getToolTip(), {
                direction: 'top',
                offset: [0, -10],
                opacity: 0.95,
                sticky: false
            });

        }
    }


    async function atualizarMarcadores(){
        await pegarDadosSnmp();
        const redIcon = new DefaultIcon({
            color: '#e63946'
        });
        for (const [ip, dados] of marcadores.entries()) {
            console.log(ip, dados);
            dados.marker.setIcon(redIcon);
        }
        console.log(marcadores.size);
        console.log("ATUALIZANDO");
    }


    // ==========================================
    // CÍRCULO DE EXEMPLO
    // ==========================================

    const circle = new Circle([-30.0346, -51.2177], {
        radius: 500,
        color: '#3388ff',
        fillOpacity: 0.15
    });

    circle.addTo(map);


    console.log("Mapa inicializado com sucesso!");

    window.monitoringMap = map;
