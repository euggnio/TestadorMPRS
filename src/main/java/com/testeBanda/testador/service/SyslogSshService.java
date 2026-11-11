package com.testeBanda.testador.service;

import com.testeBanda.testador.models.Cidades;
import com.testeBanda.testador.repository.CidadesRepository;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.Year;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.time.ZoneId;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Service
public class SyslogSshService {

    private static final Logger log = LoggerFactory.getLogger(SyslogSshService.class);

    private static final String HOST = "syslog.mp.rs.gov.br";
    private static final String USER = "eugeniocr";

    private static final String KEY =
            System.getProperty("user.home") + "/.ssh/vigia_syslog_rsa";

    private static final String BASE_DIR = "/var/log/syslogcentral";

    // Timezone do servidor syslog. Nao foi possivel verificar remotamente;
    // adotado America/Sao_Paulo como suposicao documentada.
    // O "dia atual" e obtido via date no proprio servidor SSH, entao o TZ
    // daqui so afeta Year.now() usado como fallback de ordenacao.
    private static final String TIMEZONE_SERVIDOR = "America/Sao_Paulo";

    private static final int DIAS_MAXIMO_PERIODO = 31;
    private static final String MSG_PERIODO_MAXIMO =
            "O período máximo permitido para consulta é de 31 dias. Ajuste as datas selecionadas.";
    private static final String MSG_DATA_INVALIDA =
            "A data inicial não pode ser posterior à data final.";

    private String opcaoPubkey = "PubkeyAcceptedKeyTypes"; // default para OpenSSH 7.0-8.4

    private static final Pattern HEADER_PATTERN = Pattern.compile(
            "^(\\w{3}\\s+\\d{1,2}\\s+\\d{2}:\\d{2}:\\d{2})\\s+(\\S+)\\s+([\\w\\-]+)\\[(\\w+)\\]\\s+(\\d+)\\s+(.*)$"
    );

    /**
     * Timestamp apenas (prefixo "MMM d HH:MM:ss"). Solto de proposito:
     * usada para ordenacao e filtro de periodo sem exigir o restante do
     * formato HEADER_PATTERN (que renderizacao exige). Linhas sem esse
     * prefixo nao tem data confiavel e sao descartadas do filtro.
     */
    private static final Pattern TIMESTAMP_PATTERN = Pattern.compile(
            "^(\\w{3}\\s+\\d{1,2}\\s+\\d{2}:\\d{2}:\\d{2})"
    );

    private static final String[] SECOES = {
            "User:", "Client Machine:", "NAS:", "Radius Client:", "Authentication Details:"
    };

    private static final String[] CAMPOS_USER = {
            "Security ID:", "Account Name:", "Account Domain:", "Fully Qualified Account Name:"
    };
    private static final String[] CAMPOS_CLIENT_MACHINE = {
            "Security ID:", "Account Name:", "Fully Qualified Account Name:", "OS-Version:",
            "Called Station Identifier:", "Calling Station Identifier:"
    };
    private static final String[] CAMPOS_NAS = {
            "NAS IPv4 Address:", "NAS IPv6 Address:", "NAS Identifier:", "NAS Port-Type:", "NAS Port:"
    };
    private static final String[] CAMPOS_RADIUS = {
            "Client Friendly Name:", "Client IP Address:"
    };
    private static final String[] CAMPOS_AUTH = {
            "Connection Request Policy Name:", "Network Policy Name:", "Authentication Provider:",
            "Authentication Server:", "Authentication Type:", "EAP Type:", "Account Session Identifier:"
    };

    // ---------- Cache por cidade ----------

    /**
     * Cache incremental por cidade.
     * linhas: linhas cruas com sufixo de tag @@YYYYMM, ordenadas cronologicamente.
     * contagem: mapa de linha limpa (sem tag) -> quantidade de copias no cache.
     *   Usado para dedup por conteudo completo, distinguindo:
     *   - timestamps iguais com conteudo diferente (eventos distintos) -> ambas mantidas
     *   - conteudo identico duplicado por sobreposicao de rotacao -> dedup
     *   - eventos legitimos identicos (mesmo conteudo, mesmo segundo) -> contagem aumenta
     */
    static class CacheEntry {
        List<String> linhas;
        Map<String, Integer> contagem;
        String ultimoTimestamp;
        Instant carregadoEm;
        Instant ultimaVerificacao;

        CacheEntry(List<String> linhasOrdenadas) {
            this.linhas = new ArrayList<>(linhasOrdenadas);
            this.contagem = new HashMap<>();
            for (String raw : linhasOrdenadas) {
                String clean = removerTag(raw);
                if (!clean.isBlank()) {
                    contagem.merge(clean, 1, Integer::sum);
                }
            }
            this.ultimoTimestamp = null;
            this.carregadoEm = Instant.now();
            this.ultimaVerificacao = Instant.now();
        }
    }

    private final CidadesRepository cidadesRepository;
    final Map<String, CacheEntry> cachePorCidade = new ConcurrentHashMap<>();
    private final Map<String, Lock> locksPorCidade = new ConcurrentHashMap<>();

    public SyslogSshService(CidadesRepository cidadesRepository) {
        this.cidadesRepository = cidadesRepository;
    }

    @PostConstruct
    public void detectarSsh() {
        try {
            Process p = new ProcessBuilder("ssh", "-V").start();
            String stderr = new String(p.getErrorStream().readAllBytes());
            Matcher m = Pattern.compile("OpenSSH_(\\d+)\\.(\\d+)").matcher(stderr);
            if (m.find()) {
                int major = Integer.parseInt(m.group(1));
                int minor = Integer.parseInt(m.group(2));
                // 8.5+ renomeou PubkeyAcceptedKeyTypes -> PubkeyAcceptedAlgorithms
                if (major > 8 || (major == 8 && minor >= 5)) {
                    opcaoPubkey = "PubkeyAcceptedAlgorithms";
                }
            }
            log.info("SSH detectado: {} | opção pubkey: {}", stderr.trim(), opcaoPubkey);
        } catch (Exception e) {
            log.warn("Não detectou versão SSH, usando default: {}", opcaoPubkey);
        }
    }

    // ---------- Helpers estaticos (usados tambem por CacheEntry) ----------

    static String extrairTag(String linha) {
        int idx = linha.lastIndexOf(" @@");
        if (idx >= 0 && idx + 9 <= linha.length()) {
            String tag = linha.substring(idx + 3, idx + 9);
            if (tag.matches("\\d{6}")) return tag;
        }
        return null;
    }

    static String removerTag(String linha) {
        int idx = linha.lastIndexOf(" @@");
        if (idx >= 0) {
            String resto = linha.substring(idx + 3);
            if (resto.matches("\\d{6}")) {
                return linha.substring(0, idx);
            }
        }
        return linha;
    }

    // ---------- Helpers ----------

    /** Tres primeiros octetos do IP da cidade (ex.: 172.17.178.5 -> 172.17.178). */
    String extrairSubnet(String ip) {
        if (ip == null || ip.isBlank()) return null;
        String[] o = ip.split("\\.");
        return o.length >= 3 ? o[0] + "." + o[1] + "." + o[2] : null;
    }

    private String extrairTimestamp(String linha) {
        Matcher m = TIMESTAMP_PATTERN.matcher(linha);
        return m.find() ? m.group(1) : null;
    }

    private int mesParaNumeroInt(String mes) {
        if (mes == null || mes.isEmpty()) return 0;
        return switch (mes.toLowerCase()) {
            case "jan" -> 1; case "feb" -> 2; case "mar" -> 3;
            case "apr" -> 4; case "may" -> 5; case "jun" -> 6;
            case "jul" -> 7; case "aug" -> 8; case "sep" -> 9;
            case "oct" -> 10; case "nov" -> 11; case "dec" -> 12;
            default -> 0;
        };
    }

    /**
     * Converte uma linha crua (com tag opcional @@YYYYMM) em LocalDateTime
     * utilizavel para ordenacao cronologica.
     *
     * O ano vem da tag do arquivo de origem. O mes vem da propria linha
     * (abreviacao do syslog). Se a linha indica um mes posterior ao mes da tag,
     * a linha e de ano anterior (dado stale em all.log apos virada de ano).
     */
    LocalDateTime paraDataCompleta(String rawLine) {
        String ts = extrairTimestamp(rawLine);
        if (ts == null) return LocalDateTime.MAX;

        String[] partes = ts.trim().split("\\s+");
        if (partes.length < 3) return LocalDateTime.MAX;

        int mesNum = mesParaNumeroInt(partes[0]);
        if (mesNum == 0) return LocalDateTime.MAX;

        int dia;
        try {
            dia = Integer.parseInt(partes[1]);
        } catch (NumberFormatException e) {
            return LocalDateTime.MAX;
        }

        LocalTime hora;
        try {
            hora = LocalTime.parse(partes[2]);
        } catch (Exception e) {
            return LocalDateTime.MAX;
        }

        int ano;
        String tag = extrairTag(rawLine);
        if (tag != null) {
            ano = Integer.parseInt(tag.substring(0, 4));
            int mesTag = Integer.parseInt(tag.substring(4, 6));
            if (mesNum > mesTag) {
                ano--; // linha stale de ano anterior em all.log
            }
        } else {
            ano = Year.now().getValue();
        }

        try {
            return LocalDateTime.of(LocalDate.of(ano, mesNum, dia), hora);
        } catch (Exception e) {
            return LocalDateTime.MAX;
        }
    }

    /**
     * Valida o periodo de consulta.
     * - Data inicial posterior a final: rejeitada.
     * - Periodo maximo: 31 dias corridos, contando data inicial e final (inclusivo).
     *
     * @throws IllegalArgumentException com mensagem amigavel para o usuario.
     */
    public static void validarPeriodo(String dataInicio, String dataFim) {
        if (dataInicio == null && dataFim == null) return;

        LocalDate ini = dataInicio != null ? LocalDate.parse(dataInicio) : null;
        LocalDate fim = dataFim != null ? LocalDate.parse(dataFim) : null;

        // Apenas uma data informada: tratada como dia unico
        if (ini == null) ini = fim;
        if (fim == null) fim = ini;

        if (ini.isAfter(fim)) {
            throw new IllegalArgumentException(MSG_DATA_INVALIDA);
        }

        long dias = ChronoUnit.DAYS.between(ini, fim) + 1; // inclusivo
        if (dias > DIAS_MAXIMO_PERIODO) {
            throw new IllegalArgumentException(MSG_PERIODO_MAXIMO);
        }
    }

    // ---------- Construcao dos comandos SSH ----------
    //
    // Pipeline identico ao comando manualmente validado no servidor:
    //   { fontes } | LC_ALL=C sed 's/\d127//g; s/[^\x00-\x7F]//g' | grep "<subnet>.*Wireless"
    //
    // Sem sort, sem sed G e sem --color: a ordenacao cronologica e feita
    // no Java (paraDataCompleta). Sem awk: o filtro de data e feito no
    // Java a partir do timestamp da linha (mes/dia do texto + ano da tag).
    //
    // Cada fonte recebe a tag de origem @@YYYYMM (reconstrucao do ano).
    // all.log e tagueado com o mes corrente; a heuristica de "stale"
    // (linha com mes posterior ao da tag = ano anterior) corrige viradas
    // de ano. Nao se presume que all.log contenha apenas o mes corrente:
    // ele e sempre incluido e filtrado no Java.
    //
    // `|| true` no final: grep sem match (exit 1) NAO e falha - vira
    // saida vazia tratada como "Nenhum registro". Falha real (ssh, cd)
    // mantem stdout vazio e exit != 0 -> excecao em executarSsh.

    /** Marcador de controle emitido pelas consultas sem data. Nao e registro. */
    static final String MARCADOR_HOJE = "@@HOJE=";

    /**
     * Filtro geral de eventos Wireless da unidade, validado manualmente:
     *   grep "172\.17\.178.*Wireless"
     * Os tres primeiros octetos vem de extrairSubnet(cidade.ip); os pontos
     * sao escapados. Ordem dos campos: subnet depois "Wireless".
     */
    String montarFiltroGrep(String subnet) {
        String subEsc = subnet.replace(".", "\\.");
        return "grep '" + subEsc + ".*Wireless'";
    }

    /**
     * Pipeline comum: limpeza de bytes invalidos + filtro subnet/Wireless.
     *
     * IMPORTANTE: os comandos remotos NAO podem conter aspas duplas '"':
     * no caminho Java -> ssh (Windows) elas sao removidas antes da
     * execucao no servidor, quebrando o shell (validado com sondas E2E).
     * Usar apenas aspas simples; variaveis via concatenacao '$VAR'.
     */
    private String montarPipelineFiltro(String subnet) {
        return "LC_ALL=C sed 's/\\d127//g; s/[^\\x00-\\x7F]//g' | "
                + montarFiltroGrep(subnet);
    }

    /**
     * Monta o comando final: cd + (marcador do dia) + fontes | filtro.
     *
     * @param comMarcador se true, emite "@@HOJE=AAAA-MM-DD" (data do proprio
     *                    servidor) como primeira linha, para o Java filtrar
     *                    o dia atual sem depender do relogio local.
     */
    private String montarComandoBase(String subnet, String fontes, boolean comMarcador) {
        StringBuilder sb = new StringBuilder();
        sb.append("cd ").append(BASE_DIR).append(" || exit 5; ");
        // Existencia dos arquivos: falha explicita se nao houver nenhum
        // all.log* (nao confundir com consulta vazia).
        sb.append("ls NPS*/all.log* >/dev/null 2>&1 || exit 6; ");
        if (comMarcador) {
            sb.append("echo ").append(MARCADOR_HOJE).append("$(date +%F); ");
        }
        sb.append(fontes)
                .append(" | ").append(montarPipelineFiltro(subnet))
                .append(" || true");
        return sb.toString();
    }

    /** Fonte: zcat do mes atual (glob com curinga apos YYYYMM) + all.log, com tag. */
    private static String fontesMesAtualComAllLog() {
        return "ANOMES=$(date +%Y%m); "
                + "{ zcat NPS*/all.log-$ANOMES*.gz 2>/dev/null | sed 's/$/ @@'$ANOMES'/'; "
                + "cat NPS*/all.log 2>/dev/null | sed 's/$/ @@'$ANOMES'/'; }";
    }

    /**
     * Consulta do dia atual (cache vazio): le mes atual + all.log e emite o
     * marcador do dia. O filtro de dia e feito no Java.
     */
    String montarComandoDiaAtual(String subnet) {
        return montarComandoBase(subnet, fontesMesAtualComAllLog(), true);
    }

    /**
     * Sincronizacao leve (GET subsequente): mes atual (.gz com curinga +
     * all.log) com marcador do dia. Janela de sobreposicao para rotacao.
     */
    String montarComandoSyncLeve(String subnet) {
        return montarComandoBase(subnet, fontesMesAtualComAllLog(), true);
    }

    /**
     * Sincronizacao completa (POST refresh): mes anterior + mes atual +
     * all.log, com marcador do dia. Janela maior para recuperacao apos
     * rotacao/truncamento.
     */
    String montarComandoSyncCompleta(String subnet) {
        String fontes = "MES_ATUAL=$(date +%Y%m); MES_ANTERIOR=$(date -d '1 month ago' +%Y%m); "
                + "{ zcat NPS*/all.log-$MES_ANTERIOR*.gz 2>/dev/null | sed 's/$/ @@'$MES_ANTERIOR'/'; "
                + "zcat NPS*/all.log-$MES_ATUAL*.gz 2>/dev/null | sed 's/$/ @@'$MES_ATUAL'/'; "
                + "cat NPS*/all.log 2>/dev/null | sed 's/$/ @@'$MES_ATUAL'/'; }";
        return montarComandoBase(subnet, fontes, true);
    }

    /**
     * Consulta por intervalo de datas: zcat dos arquivos DIARIOS
     * (all.log-YYYYMMDD*.gz, rotação ~06:40 - confirmado no servidor) que
     * cobrem o periodo + all.log sempre incluso (nao se presume que
     * contenha apenas o mes corrente). Sem marcador e sem filtro de data
     * no servidor: o Java filtra pelo timestamp da linha. Filtro de data
     * baseado em $1/$2 do awk nao e usado (formato nao confirmado no
     * servidor).
     */
    String montarComandoRange(String subnet, String dataInicio, String dataFim) {
        List<String> dias = calcularDiasRange(dataInicio, dataFim);
        StringBuilder fontes = new StringBuilder("{ ");
        for (String aaaammdd : dias) {
            fontes.append("zcat NPS*/all.log-").append(aaaammdd)
                    .append("*.gz 2>/dev/null | sed 's/$/ @@")
                    .append(aaaammdd, 0, 6).append("/'; ");
        }
        String yyyymmAtual = YearMonth.now(ZoneId.of(TIMEZONE_SERVIDOR))
                .format(DateTimeFormatter.ofPattern("yyyyMM"));
        fontes.append("cat NPS*/all.log 2>/dev/null | sed 's/$/ @@")
                .append(yyyymmAtual).append("/'; }");

        return montarComandoBase(subnet, fontes.toString(), false);
    }

    /**
     * Calcula os arquivos diarios (YYYYMMDD) necessarios para cobrir o
     * periodo [dataInicio, dataFim], INCLUSIVE o arquivo do dia seguinte
     * ao fim.
     *
     * Rotação diaria confirmada no servidor: all.log-YYYYMMDD.gz e
     * criada ~06:40 e contem (D-1 06:40 -> D 06:40). Logo:
     *   - arquivo de dataInicio cobre a madrugada do primeiro dia;
     *   - arquivo de dataFim+1 cobre 06:40 ate 24:00 do ultimo dia
     *     (sem ele, ranges que terminam na virada do mes perderiam a
     *     tarde/noite do dia do fim - esse arquivo esta no MES SEGUINTE).
     * Arquivos ausentes (fora da retencao ou dia corrente) sao ignorados
     * pelo glob sem curinga que case -> zcat falha silenciosamente.
     */
    static List<String> calcularDiasRange(String dataInicio, String dataFim) {
        LocalDate ini = LocalDate.parse(dataInicio);
        LocalDate fim = LocalDate.parse(dataFim);
        List<String> dias = new ArrayList<>();
        DateTimeFormatter fmt = DateTimeFormatter.ofPattern("yyyyMMdd");
        for (LocalDate d = ini; !d.isAfter(fim.plusDays(1)); d = d.plusDays(1)) {
            dias.add(d.format(fmt));
        }
        return dias;
    }

    // ---------- Filtro de data no Java ----------

    /**
     * Extrai a data do dia (@@HOJE=AAAA-MM-DD) emitida pelo proprio
     * servidor. Retorna null se ausente (ex.: falha de SSH com cache
     * preservado - o chamador usa o relogio local).
     */
    static LocalDate extrairMarcadorHoje(List<String> linhas) {
        for (String l : linhas) {
            if (l.startsWith(MARCADOR_HOJE)) {
                try {
                    return LocalDate.parse(l.substring(MARCADOR_HOJE.length()).trim());
                } catch (Exception e) {
                    return null;
                }
            }
        }
        return null;
    }

    /** Remove as linhas de controle (marcador) da saida SSH. */
    static List<String> semMarcador(List<String> linhas) {
        List<String> r = new ArrayList<>();
        for (String l : linhas) {
            if (!l.startsWith(MARCADOR_HOJE)) r.add(l);
        }
        return r;
    }

    /**
     * Filtra linhas pelo periodo inclusivo [ini, fim] usando o timestamp
     * reconstruido: mes/dia do proprio texto da linha ("Jul  7 19:02:05"),
     * ano da tag @@YYYYMM. Linhas sem data confiavel sao descartadas.
     */
    List<String> filtrarPorPeriodo(List<String> linhas, LocalDate ini, LocalDate fim) {
        List<String> r = new ArrayList<>();
        for (String linha : linhas) {
            LocalDateTime dt = paraDataCompleta(linha);
            if (dt == LocalDateTime.MAX) continue;
            LocalDate d = dt.toLocalDate();
            if (!d.isBefore(ini) && !d.isAfter(fim)) r.add(linha);
        }
        return r;
    }

    /**
     * Remove duplicatas exatas entre fontes (linha presente no .gz e ainda
     * em all.log apos rotacao), preservando a primeira ocorrencia.
     * Usado APENAS no resultado de consultas com periodo - nunca no cache,
     * que mantem contagem propria em sincronizarCache.
     */
    static List<String> dedupLimpo(List<String> linhas) {
        Set<String> vistas = new HashSet<>();
        List<String> r = new ArrayList<>();
        for (String linha : linhas) {
            if (vistas.add(removerTag(linha))) r.add(linha);
        }
        return r;
    }

    // ---------- Execucao SSH ----------

    /**
     * Executa o comando via SSH e retorna as linhas de stdout.
     * Package-private para permitir stub nos testes.
     *
     * Falha real (exit != 0 e stdout vazio) lanca excecao - distingue
     * "consulta vazia" (exit 0, 0 linhas) de "comando falhou".
     * Credenciais nao sao logadas; apenas o comando remoto (sem segredos).
     */
    List<String> executarSsh(String comandoRemoto) throws Exception {
        log.info("SSH comando remoto: {}", comandoRemoto);

        ProcessBuilder pb = new ProcessBuilder(
                "ssh",
                "-o", "IdentitiesOnly=yes",
                "-o", opcaoPubkey + "=+ssh-rsa",
                "-o", "BatchMode=yes",
                "-o", "ConnectTimeout=15",
                "-i", KEY,
                USER + "@" + HOST,
                comandoRemoto
        );

        Process process = pb.start();
        @SuppressWarnings("unchecked")
        List<String>[] resultados = new ArrayList[]{new ArrayList<>(), new ArrayList<>()};

        Thread stdoutThread = new Thread(() -> {
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                resultados[0] = reader.lines()
                        .filter(l -> l != null && !l.isBlank())
                        .collect(Collectors.toList());
            } catch (Exception ignored) {}
        });

        Thread stderrThread = new Thread(() -> {
            try (BufferedReader errReader = new BufferedReader(
                    new InputStreamReader(process.getErrorStream(), StandardCharsets.UTF_8))) {
                resultados[1] = errReader.lines().collect(Collectors.toList());
            } catch (Exception ignored) {}
        });

        stdoutThread.start();
        stderrThread.start();
        stdoutThread.join();
        stderrThread.join();

        String erro = String.join("\n", resultados[1]);
        int exit = process.waitFor();
        if (exit != 0 && resultados[0].isEmpty()) {
            log.error("SSH falhou (exit={}): {}", exit, erro);
            throw new RuntimeException("Falha ao executar SSH (exit=" + exit + "): " + erro);
        }
        log.info("SSH ok, {} linhas recebidas", resultados[0].size());
        return resultados[0];
    }

    // ---------- Cache ----------

    /**
     * Sincroniza o cache com linhas novas obtidas via SSH.
     *
     * Estrategia de dedup por conjunto de conteudo (linha limpa, sem tag):
     * - Linha limpa ja conhecida no cache -> descartada (sobreposicao de
     *   rotacao entre .gz e all.log, ou re-sync da mesma janela).
     * - Linha limpa nova (conteudo diferente) -> adicionada.
     * - Duplicatas exatas DENTRO da mesma resposta tambem sao colapsadas.
     *
     * Linhas byte-a-byte identicas sao tratadas como o MESMO evento: no NPS
     * eventos reais distintos diferem em algum campo (sessao, estacao etc),
     * entao repeticoes identicas sao artefato de fonte, nao eventos novos.
     * Isso mantem o cache estavel entre syncs (nunca re-adiciona o que ja
     * tem) sem reconstruir o cache indiscriminadamente.
     *
     * Se a SSH falhar, o cache e preservado (o chamador trata a excecao).
     */
    void sincronizarCache(CacheEntry cache, List<String> linhasNovas) {
        Set<String> vistas = new HashSet<>();
        List<String> realmenteNovas = new ArrayList<>();

        for (String raw : linhasNovas) {
            String clean = removerTag(raw);
            if (clean.isBlank()) continue;
            if (!vistas.add(clean)) continue;                 // dup na propria resposta
            if (cache.contagem.containsKey(clean)) continue;  // ja no cache (rotacao)
            realmenteNovas.add(raw);
        }

        if (!realmenteNovas.isEmpty()) {
            for (String raw : realmenteNovas) {
                String clean = removerTag(raw);
                cache.contagem.merge(clean, 1, Integer::sum);
                cache.linhas.add(raw);
            }
            cache.linhas.sort(Comparator.comparing(this::paraDataCompleta));
            cache.ultimoTimestamp = calcularUltimoTimestamp(cache);
            cache.carregadoEm = Instant.now();
            log.debug("Cache sincronizado: {} linhas novas adicionadas", realmenteNovas.size());
        }
        cache.ultimaVerificacao = Instant.now();
    }

    /**
     * Retorna o timestamp da ultima linha valida (que casa com HEADER_PATTERN),
     * ignorando linhas invalidas no final da lista.
     */
    String calcularUltimoTimestamp(CacheEntry cache) {
        for (int i = cache.linhas.size() - 1; i >= 0; i--) {
            String ts = extrairTimestamp(cache.linhas.get(i));
            if (ts != null) return ts;
        }
        return null;
    }

    // ---------- Cache info ----------

    public List<Map<String, Object>> infosCache() {
        List<Map<String, Object>> lista = new ArrayList<>();
        for (Map.Entry<String, CacheEntry> e : cachePorCidade.entrySet()) {
            Map<String, Object> info = new LinkedHashMap<>();
            info.put("cidade", e.getKey());
            info.put("linhas", e.getValue().linhas.size());
            info.put("ultimoTimestamp", e.getValue().ultimoTimestamp);
            info.put("carregadoEm", e.getValue().carregadoEm.toString());
            info.put("ultimaVerificacao", e.getValue().ultimaVerificacao.toString());
            lista.add(info);
        }
        return lista;
    }

    // ---------- Ponto de entrada: busca por cidade ----------

    /**
     * Consulta por cidade.
     * - Sem datas: busca do dia atual (1a vez) ou sincroniza cache (subsequente).
     * - Com datas: consulta o periodo selecionado sem tocar no cache incremental.
     */
    public String buscarLogsPorCidade(String nomeCidade, String dataInicio, String dataFim) {
        return processarConsulta(nomeCidade, dataInicio, dataFim, false);
    }

    /**
     * Forca a sincronizacao do cache via SSH (POST /refresh).
     * Usa janela de sobreposicao maior (mes anterior + mes atual + all.log).
     * Nao apaga o cache; apenas incorpora linhas novas.
     */
    public String atualizarCidade(String nomeCidade) {
        return processarConsulta(nomeCidade, null, null, true);
    }

    private String processarConsulta(String nomeCidade, String dataInicio, String dataFim,
                                     boolean syncCompleta) {
        // Validacao de periodo (backend)
        try {
            validarPeriodo(dataInicio, dataFim);
        } catch (IllegalArgumentException e) {
            return paginaErro(e);
        }

        Cidades cidade = cidadesRepository.findById(nomeCidade).orElse(null);
        if (cidade == null || cidade.ip == null) {
            return paginaErro(new RuntimeException("Cidade não encontrada ou sem IP: " + nomeCidade));
        }
        String subnet = extrairSubnet(cidade.ip);
        if (subnet == null) {
            return paginaErro(new RuntimeException("IP inválido para " + nomeCidade + ": " + cidade.ip));
        }

        Lock lock = locksPorCidade.computeIfAbsent(nomeCidade, k -> new ReentrantLock());
        lock.lock();
        try {
            if (dataInicio != null || dataFim != null) {
                // Consulta com filtro de data: independente, nao modifica cache
                return consultaComRange(nomeCidade, subnet, dataInicio, dataFim);
            } else {
                // Sem datas: usa/sincroniza cache incremental
                return consultaSemData(nomeCidade, subnet, syncCompleta);
            }
        } finally {
            lock.unlock();
        }
    }

    /**
     * Consulta com intervalo de datas. Nao le nem escreve o cache incremental.
     * Filtra o periodo no Java (timestamp reconstruido), remove duplicatas
     * entre fontes (.gz x all.log) e ordena cronologicamente.
     */
    private String consultaComRange(String nomeCidade, String subnet,
                                    String dataInicio, String dataFim) {
        // Apenas uma data informada: dia unico
        if (dataInicio == null) dataInicio = dataFim;
        if (dataFim == null) dataFim = dataInicio;

        LocalDate ini = LocalDate.parse(dataInicio);
        LocalDate fim = LocalDate.parse(dataFim);

        String cmd = montarComandoRange(subnet, dataInicio, dataFim);
        List<String> linhas;
        try {
            linhas = executarSsh(cmd);
        } catch (Exception e) {
            log.error("SSH falhou na consulta de range para {}", nomeCidade, e);
            return paginaErro(e);
        }
        List<String> dentroDoPeriodo = filtrarPorPeriodo(semMarcador(linhas), ini, fim);
        List<String> semDuplicatas = dedupLimpo(dentroDoPeriodo);
        semDuplicatas.sort(Comparator.comparing(this::paraDataCompleta));
        return renderizarCidadeHtml(nomeCidade, semDuplicatas);
    }

    /**
     * Consulta sem datas.
     * - Sem cache: busca a janela (mes atual + all.log) e exibe apenas o
     *   dia atual (data vinda do marcador do servidor).
     * - Com cache: sincroniza via SSH (leve ou completa) e exibe o dia
     *   atual do cache.
     * - Se SSH falhar com cache existente: preserva o cache e registra a
     *   falha (exibe o dia atual com base no relogio local).
     * - Falha SSH sem cache: pagina de erro.
     */
    private String consultaSemData(String nomeCidade, String subnet, boolean syncCompleta) {
        CacheEntry cache = cachePorCidade.get(nomeCidade);
        LocalDate hojeServidor = null;

        if (cache == null) {
            String cmd = montarComandoDiaAtual(subnet);
            List<String> linhas;
            try {
                linhas = executarSsh(cmd);
            } catch (Exception e) {
                log.error("SSH falhou na consulta inicial de {}", nomeCidade, e);
                return paginaErro(e);
            }
            hojeServidor = extrairMarcadorHoje(linhas);
            List<String> limpas = semMarcador(linhas);
            limpas.sort(Comparator.comparing(this::paraDataCompleta));
            CacheEntry novo = new CacheEntry(limpas);
            novo.ultimoTimestamp = calcularUltimoTimestamp(novo);
            cachePorCidade.put(nomeCidade, novo);
        } else {
            String cmd = syncCompleta ? montarComandoSyncCompleta(subnet) : montarComandoSyncLeve(subnet);
            try {
                List<String> novasLinhas = executarSsh(cmd);
                hojeServidor = extrairMarcadorHoje(novasLinhas);
                sincronizarCache(cache, semMarcador(novasLinhas));
            } catch (Exception e) {
                // Preservar cache valido e registrar falha
                log.error("SSH falhou na sincronização de {} - mantendo cache existente ({} linhas)",
                        nomeCidade, cache.linhas.size(), e);
            }
        }

        CacheEntry entry = cachePorCidade.get(nomeCidade);
        if (entry == null) return renderizarCidadeHtml(nomeCidade, new ArrayList<>());

        // Exibe apenas o dia atual: data do servidor (marcador) ou, se o
        // SSH falhou, relogio local na timezone assumida do servidor.
        LocalDate hoje = hojeServidor != null
                ? hojeServidor
                : LocalDate.now(ZoneId.of(TIMEZONE_SERVIDOR));
        List<String> doDia = filtrarPorPeriodo(entry.linhas, hoje, hoje);
        return renderizarCidadeHtml(nomeCidade, doDia);
    }

    // ---------- Ponto de entrada: shell HTML (sem chamada SSH) ----------

    public String buscarLogsHtml() {
        List<Cidades> cidades = cidadesRepository.findAll();

        StringBuilder html = new StringBuilder();
        html.append(cabecalhoHtml());

        html.append("<div class=\"seletor-container\">");
        html.append("<label for=\"seletor-cidade\">Selecione a cidade:</label> ");
        html.append("<select id=\"seletor-cidade\" onchange=\"carregarCidade(this.value)\">");
        html.append("<option value=\"\">-- Selecione --</option>");
        for (Cidades c : cidades) {
            if (c.ip != null && !c.ip.isBlank()) {
                html.append("<option value=\"").append(escapeHtml(c.nome)).append("\">")
                        .append(escapeHtml(c.nome))
                        .append(" (").append(escapeHtml(c.ip)).append(")</option>");
            }
        }
        html.append("</select>");
        html.append("<button class=\"atualizar-btn\" onclick=\"atualizarCidade()\" title=\"Atualizar logs da cidade selecionada\">Atualizar</button>");
        html.append("</div>");

        html.append("<div class=\"filtro-data-container\">");
        html.append("<label for=\"data-inicio\">De:</label>");
        html.append("<input type=\"date\" id=\"data-inicio\" onchange=\"recarregarSeCidadeSelecionada()\">");
        html.append("<label for=\"data-fim\">Até:</label>");
        html.append("<input type=\"date\" id=\"data-fim\" onchange=\"recarregarSeCidadeSelecionada()\">");
        html.append("<button type=\"button\" class=\"limpar-btn\" onclick=\"limparDatas()\" "
                + "title=\"Limpar as datas e voltar para a consulta do dia\">Limpar datas</button>");
        html.append("</div>");

        html.append("<div id=\"logs-container\"></div>");

        html.append(rodapeHtml());
        return html.toString();
    }

    // ---------- Renderizacao de uma cidade ----------

    private String renderizarCidadeHtml(String nomeCidade, List<String> linhas) {
        StringBuilder html = new StringBuilder();
        if (linhas.isEmpty()) {
            html.append("<p class=\"vazio\">Nenhum registro encontrado para ")
                    .append(escapeHtml(nomeCidade)).append(".</p>");
        } else {
            for (String linha : linhas) {
                html.append(renderizarLinha(linha));
            }
        }
        return html.toString();
    }

    // ---------- Parsing das linhas do NPS ----------

    private String renderizarLinha(String linhaOriginal) {
        String linha = removerTag(linhaOriginal);
        Matcher m = HEADER_PATTERN.matcher(linha);

        if (!m.matches()) {
            return "<div class=\"log-card log-desconhecido\"><pre>"
                    + escapeHtml(linha) + "</pre></div>";
        }

        String data = m.group(1);
        String hostLog = m.group(2);
        String status = m.group(4);
        String eventId = m.group(5);
        String resto = m.group(6);

        int idxUser = resto.indexOf("User:");
        String descricao = idxUser >= 0 ? resto.substring(0, idxUser) : resto;

        Map<String, Map<String, String>> blocos = idxUser >= 0
                ? separarSecoes(resto.substring(idxUser))
                : new LinkedHashMap<>();

        boolean negado = status.toLowerCase().contains("fail");

        StringBuilder card = new StringBuilder();
        card.append("<div class=\"log-card ").append(negado ? "negado" : "concedido").append("\">");

        card.append("<div class=\"log-topo\">")
                .append("<span class=\"badge ").append(negado ? "badge-negado" : "badge-ok").append("\">")
                .append(negado ? "ACESSO NEGADO" : "ACESSO CONCEDIDO").append("</span>")
                .append("<span class=\"data\">").append(escapeHtml(data)).append("</span>")
                .append("<span class=\"host\">").append(escapeHtml(hostLog)).append("</span>")
                .append("<span class=\"evento\">Evento ").append(escapeHtml(eventId)).append("</span>")
                .append("</div>");

        card.append("<p class=\"descricao\">").append(escapeHtml(descricao.trim())).append("</p>");

        card.append("<div class=\"log-grid\">");
        card.append(renderizarBloco("Usuário", blocos.get("User:")));
        card.append(renderizarBloco("Estação Cliente", blocos.get("Client Machine:")));
        card.append(renderizarBloco("NAS", blocos.get("NAS:")));
        card.append(renderizarBloco("Cliente RADIUS", blocos.get("RADIUS Client:")));
        card.append(renderizarBloco("Autenticação", blocos.get("Authentication Details:")));
        card.append("</div>");

        card.append("</div>");
        return card.toString();
    }

    private Map<String, Map<String, String>> separarSecoes(String corpo) {
        Map<String, Map<String, String>> resultado = new LinkedHashMap<>();
        List<int[]> posicoes = new ArrayList<>();

        for (int i = 0; i < SECOES.length; i++) {
            int pos = corpo.indexOf(SECOES[i]);
            if (pos >= 0) posicoes.add(new int[]{i, pos});
        }
        posicoes.sort((a, b) -> Integer.compare(a[1], b[1]));

        for (int k = 0; k < posicoes.size(); k++) {
            int secaoIdx = posicoes.get(k)[0];
            int inicio = posicoes.get(k)[1] + SECOES[secaoIdx].length();
            int fim = (k + 1 < posicoes.size()) ? posicoes.get(k + 1)[1] : corpo.length();
            String conteudo = corpo.substring(inicio, fim);
            resultado.put(SECOES[secaoIdx], extrairCampos(conteudo, camposDaSecao(SECOES[secaoIdx])));
        }
        return resultado;
    }

    private String[] camposDaSecao(String secao) {
        switch (secao) {
            case "User:": return CAMPOS_USER;
            case "Client Machine:": return CAMPOS_CLIENT_MACHINE;
            case "NAS:": return CAMPOS_NAS;
            case "RADIUS Client:": return CAMPOS_RADIUS;
            case "Authentication Details:": return CAMPOS_AUTH;
            default: return new String[0];
        }
    }

    private Map<String, String> extrairCampos(String texto, String[] labels) {
        Map<String, String> campos = new LinkedHashMap<>();
        List<int[]> posicoes = new ArrayList<>();

        for (int i = 0; i < labels.length; i++) {
            int pos = texto.indexOf(labels[i]);
            if (pos >= 0) posicoes.add(new int[]{i, pos});
        }
        posicoes.sort((a, b) -> Integer.compare(a[1], b[1]));

        for (int k = 0; k < posicoes.size(); k++) {
            int labelIdx = posicoes.get(k)[0];
            int inicio = posicoes.get(k)[1] + labels[labelIdx].length();
            int fim = (k + 1 < posicoes.size()) ? posicoes.get(k + 1)[1] : texto.length();
            String valor = texto.substring(inicio, fim).trim();
            campos.put(labels[labelIdx].replace(":", ""), valor.isEmpty() ? "-" : valor);
        }
        return campos;
    }

    private String renderizarBloco(String titulo, Map<String, String> campos) {
        if (campos == null || campos.isEmpty()) return "";

        StringBuilder sb = new StringBuilder();
        sb.append("<div class=\"bloco\"><h4>").append(escapeHtml(titulo)).append("</h4><ul>");
        for (Map.Entry<String, String> e : campos.entrySet()) {
            sb.append("<li><span class=\"chave\">").append(escapeHtml(e.getKey())).append(":</span> ")
                    .append("<span class=\"valor\">").append(escapeHtml(e.getValue())).append("</span></li>");
        }
        sb.append("</ul></div>");
        return sb.toString();
    }

    private String escapeHtml(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;");
    }

    // ---------- HTML ----------

    private String cabecalhoHtml() {
        return "<!DOCTYPE html>"
                + "<html lang=\"pt-BR\"><head><meta charset=\"UTF-8\"><title>Logzeitor NPS - Wireless</title>"
                + "<style>"
                + "body{font-family:Segoe UI,Arial,sans-serif;background:#f4f6f8;margin:0;padding:24px;color:#1f2933;}"
                + "h1{font-size:20px;margin-bottom:16px;position:relative;}"
                + ".vazio{color:#6b7280;text-align:center;}"
                + ".seletor-container{margin-bottom:12px;padding:12px 16px;background:#fff;border-radius:8px;"
                + "box-shadow:0 1px 3px rgba(0,0,0,0.08);display:flex;align-items:center;gap:12px;}"
                + ".seletor-container label{font-weight:600;font-size:14px;color:#374151;}"
                + ".seletor-container select{padding:8px 12px;border:1px solid #d1d5db;border-radius:6px;"
                + "font-size:14px;background:#fff;cursor:pointer;min-width:300px;}"
                + ".atualizar-btn{padding:8px 16px;background:#10b981;color:#fff;border:none;border-radius:6px;"
                + "cursor:pointer;font-weight:600;font-size:13px;}"
                + ".atualizar-btn:hover{background:#059669;}"
                + ".filtro-data-container{margin-bottom:20px;padding:12px 16px;background:#fff;border-radius:8px;"
                + "box-shadow:0 1px 3px rgba(0,0,0,0.08);display:flex;align-items:center;gap:12px;}"
                + ".filtro-data-container label{font-weight:600;font-size:14px;color:#374151;}"
                + ".filtro-data-container input{padding:6px 10px;border:1px solid #d1d5db;border-radius:6px;font-size:14px;}"
                + ".limpar-btn{padding:6px 14px;background:#ef4444;color:#fff;border:none;border-radius:6px;"
                + "cursor:pointer;font-weight:600;font-size:13px;transition:background .2s,transform .1s;}"
                + ".limpar-btn:hover{background:#dc2626;}"
                + ".limpar-btn:active{transform:scale(.94);}"
                + ".loader-wrap{display:flex;flex-direction:column;align-items:center;padding:24px 12px;animation:surgir .35s ease;}"
                + ".loader-roda{width:78px;height:78px;display:block;}"
                + ".loader-roda .roda{transform-box:view-box;transform-origin:60px 60px;animation:giro 1.1s linear infinite;}"
                + ".loader-roda .hamster{animation:correr .28s ease-in-out infinite alternate;}"
                + ".loader-roda .perna{transform-box:view-box;animation:passo .28s ease-in-out infinite alternate;}"
                + ".loader-roda .p1{transform-origin:50px 72px;}"
                + ".loader-roda .p2{transform-origin:55px 73px;animation-delay:-.14s;}"
                + ".loader-roda .p3{transform-origin:64px 73px;animation-delay:-.14s;}"
                + ".loader-roda .p4{transform-origin:69px 72px;}"
                + "@keyframes giro{to{transform:rotate(360deg);}}"
                + "@keyframes correr{from{transform:translateY(0);}to{transform:translateY(-2px);}}"
                + "@keyframes passo{from{transform:rotate(-24deg);}to{transform:rotate(24deg);}}"
                + ".loader-text{margin:8px 0 0;color:#6b7280;font-size:14px;font-style:italic;}"
                + ".loader-text .ponto{opacity:.15;animation:pisca 1.2s infinite;font-weight:700;}"
                + ".loader-text .ponto:nth-child(2){animation-delay:.2s;}"
                + ".loader-text .ponto:nth-child(3){animation-delay:.4s;}"
                + "@keyframes pisca{0%,60%,100%{opacity:.15;}30%{opacity:1;}}"
                + ".loader-frase{margin:6px 0 0;color:#9ca3af;font-size:13px;text-align:center;max-width:360px;min-height:18px;}"
                + ".loader-frase.troca{animation:surgir .4s ease;}"
                + "@keyframes surgir{from{opacity:0;transform:translateY(8px) scale(.98);}to{opacity:1;transform:none;}}"
                + ".aguardando{animation:pulsa 1.4s ease-in-out infinite;}"
                + "@keyframes pulsa{0%,100%{opacity:.55;}50%{opacity:1;}}"
                + ".cache-badge{display:inline-block;background:#3b82f6;color:#fff;font-size:11px;"
                + "padding:2px 8px;border-radius:999px;cursor:pointer;vertical-align:middle;margin-left:8px;}"
                + ".cache-badge:hover{background:#2563eb;}"
                + ".cache-tooltip{position:fixed;background:#1e293b;color:#e2e8f0;padding:12px 16px;"
                + "border-radius:8px;font-size:12px;z-index:100;max-width:400px;"
                + "box-shadow:0 4px 12px rgba(0,0,0,0.2);}"
                + ".cache-tooltip table{width:100%;border-collapse:collapse;}"
                + ".cache-tooltip th{text-align:left;color:#94a3b8;padding:4px 8px 4px 0;font-weight:500;}"
                + ".cache-tooltip td{padding:4px 8px 4px 0;border-top:1px solid #334155;}"
                + ".log-card{background:#fff;border-radius:10px;padding:16px 20px;margin-bottom:14px;"
                + "box-shadow:0 1px 3px rgba(0,0,0,0.08);border-left:5px solid #9ca3af;}"
                + ".log-card.negado{border-left-color:#dc2626;}"
                + ".log-card.concedido{border-left-color:#16a34a;}"
                + ".log-topo{display:flex;flex-wrap:wrap;gap:12px;align-items:center;margin-bottom:8px;font-size:13px;color:#4b5563;}"
                + ".badge{font-weight:600;font-size:12px;padding:2px 10px;border-radius:999px;color:#fff;}"
                + ".badge-negado{background:#dc2626;}"
                + ".badge-ok{background:#16a34a;}"
                + ".descricao{margin:6px 0 12px 0;color:#374151;font-size:14px;}"
                + ".log-grid{display:grid;grid-template-columns:repeat(auto-fit,minmax(220px,1fr));gap:12px;}"
                + ".bloco h4{margin:0 0 6px 0;font-size:13px;color:#111827;border-bottom:1px solid #e5e7eb;padding-bottom:4px;}"
                + ".bloco ul{list-style:none;margin:0;padding:0;font-size:12.5px;}"
                + ".bloco li{margin-bottom:3px;word-break:break-word;}"
                + ".chave{color:#6b7280;}"
                + ".valor{color:#111827;font-weight:500;}"
                + ".log-desconhecido pre{white-space:pre-wrap;font-size:12px;}"
                + "</style></head><body>"
                + "<h1>Logzeitor NPS - Rede Wireless <span id=\"cache-badge\" class=\"cache-badge\" "
                + "onmouseenter=\"mostrarInfoCache(event)\" "
                + "onmouseleave=\"esconderInfoCache()\">0</span></h1>"
                + "<div id=\"cache-tooltip\" class=\"cache-tooltip\" style=\"display:none;\"></div>";
    }

    private String rodapeHtml() {
        return "<script>"
                + "function validarPeriodo() {"
                + "  var di = document.getElementById('data-inicio').value;"
                + "  var df = document.getElementById('data-fim').value;"
                + "  if (di && df) {"
                + "    var d1 = new Date(di + 'T00:00:00');"
                + "    var d2 = new Date(df + 'T00:00:00');"
                + "    if (d1 > d2) {"
                + "      alert('A data inicial não pode ser posterior à data final.');"
                + "      return false;"
                + "    }"
                + "    var diff = Math.round((d2 - d1) / (1000 * 60 * 60 * 24)) + 1;"
                + "    if (diff > 31) {"
                + "      alert('O período máximo permitido para consulta é de 31 dias. Ajuste as datas selecionadas.');"
                + "      return false;"
                + "    }"
                + "  }"
                + "  return true;"
                + "}"
                + "var FRASES_LOADER = ["
                + "'Lendo as linhas do syslog...',"
                + "'Separando acesso e contabilidade...',"
                + "'Convencendo o sed a colaborar...',"
                + "'Procurando o log que se escondeu...',"
                + "'Conferindo a rotação diária dos .gz...',"
                + "'Traduzindo eventos do Windows...',"
                + "'Contando acessos wireless um por um...',"
                + "'Raspando bytes invisíveis do syslog...',"
                + "'Fazendo amizade com o servidor...',"
                + "'Quase lá... o hamster está correndo!'"
                + "];"
                + "var fraseTimer = null;"
                + "function pararFrases() { if (fraseTimer) { clearInterval(fraseTimer); fraseTimer = null; } }"
                + "function iniciarFrases() {"
                + "  pararFrases();"
                + "  var el = document.getElementById('loader-frase');"
                + "  if (!el) return;"
                + "  var i = Math.floor(Math.random() * FRASES_LOADER.length);"
                + "  el.textContent = FRASES_LOADER[i];"
                + "  fraseTimer = setInterval(function() {"
                + "    var atual = document.getElementById('loader-frase');"
                + "    if (!atual) { pararFrases(); return; }"
                + "    i = (i + 1) % FRASES_LOADER.length;"
                + "    atual.classList.remove('troca');"
                + "    void atual.offsetWidth;"
                + "    atual.classList.add('troca');"
                + "    atual.textContent = FRASES_LOADER[i];"
                + "  }, 2500);"
                + "}"
                + "function hamsterSvg() {"
                + "  return '<svg class=\"loader-roda\" viewBox=\"0 0 120 120\" aria-hidden=\"true\">'"
                + "    + '<g class=\"roda\">'"
                + "      + '<circle cx=\"60\" cy=\"60\" r=\"52\" fill=\"none\" stroke=\"#e5e7eb\" stroke-width=\"6\"/>'"
                + "      + '<circle cx=\"60\" cy=\"60\" r=\"52\" fill=\"none\" stroke=\"#00adb5\" stroke-width=\"6\" stroke-dasharray=\"24 20\"/>'"
                + "      + '<line x1=\"60\" y1=\"8\" x2=\"60\" y2=\"112\" stroke=\"#cbd5e1\" stroke-width=\"3\"/>'"
                + "      + '<line x1=\"8\" y1=\"60\" x2=\"112\" y2=\"60\" stroke=\"#cbd5e1\" stroke-width=\"3\"/>'"
                + "      + '<line x1=\"23.2\" y1=\"23.2\" x2=\"96.8\" y2=\"96.8\" stroke=\"#cbd5e1\" stroke-width=\"3\"/>'"
                + "      + '<line x1=\"96.8\" y1=\"23.2\" x2=\"23.2\" y2=\"96.8\" stroke=\"#cbd5e1\" stroke-width=\"3\"/>'"
                + "      + '<circle cx=\"60\" cy=\"60\" r=\"6\" fill=\"#9ca3af\"/>'"
                + "    + '</g>'"
                + "    + '<g class=\"hamster\">'"
                + "      + '<path d=\"M43 66 q-7 2 -8 -4\" stroke=\"#d97706\" stroke-width=\"3\" fill=\"none\" stroke-linecap=\"round\"/>'"
                + "      + '<line class=\"perna p1\" x1=\"50\" y1=\"72\" x2=\"46\" y2=\"84\" stroke=\"#d97706\" stroke-width=\"4\" stroke-linecap=\"round\"/>'"
                + "      + '<line class=\"perna p2\" x1=\"55\" y1=\"73\" x2=\"52\" y2=\"84\" stroke=\"#d97706\" stroke-width=\"4\" stroke-linecap=\"round\"/>'"
                + "      + '<line class=\"perna p3\" x1=\"64\" y1=\"73\" x2=\"67\" y2=\"84\" stroke=\"#d97706\" stroke-width=\"4\" stroke-linecap=\"round\"/>'"
                + "      + '<line class=\"perna p4\" x1=\"69\" y1=\"72\" x2=\"73\" y2=\"84\" stroke=\"#d97706\" stroke-width=\"4\" stroke-linecap=\"round\"/>'"
                + "      + '<ellipse cx=\"58\" cy=\"64\" rx=\"15\" ry=\"11\" fill=\"#f59e0b\"/>'"
                + "      + '<ellipse cx=\"58\" cy=\"67\" rx=\"10\" ry=\"7\" fill=\"#fde68a\"/>'"
                + "      + '<circle cx=\"72\" cy=\"55\" r=\"9\" fill=\"#f59e0b\"/>'"
                + "      + '<circle cx=\"68\" cy=\"47\" r=\"3.5\" fill=\"#d97706\"/>'"
                + "      + '<circle cx=\"68\" cy=\"47\" r=\"1.6\" fill=\"#fca5a5\"/>'"
                + "      + '<circle cx=\"75.5\" cy=\"53\" r=\"1.7\" fill=\"#1f2933\"/>'"
                + "      + '<circle cx=\"76.2\" cy=\"52.4\" r=\"0.6\" fill=\"#fff\"/>'"
                + "      + '<circle cx=\"81\" cy=\"56\" r=\"1.5\" fill=\"#92400e\"/>'"
                + "    + '</g></svg>';"
                + "}"
                + "function htmlLoader(titulo) {"
                + "  return '<div class=\"loader-wrap\">' + hamsterSvg()"
                + "    + '<p class=\"loader-text\">' + titulo"
                + "    + '<span class=\"ponto\">.</span><span class=\"ponto\">.</span>"
                + "<span class=\"ponto\">.</span></p>'"
                + "    + '<p class=\"loader-frase\" id=\"loader-frase\"></p></div>';"
                + "}"
                + "function mostrarLoader(container, titulo) {"
                + "  container.innerHTML = htmlLoader(titulo);"
                + "  iniciarFrases();"
                + "}"
                + "function carregarCidade(nome) {"
                + "  if (!validarPeriodo()) return;"
                + "  var container = document.getElementById('logs-container');"
                + "  if (!nome) { pararFrases(); container.innerHTML = ''; return; }"
                + "  var di = document.getElementById('data-inicio').value;"
                + "  var df = document.getElementById('data-fim').value;"
                + "  if ((di && !df) || (!di && df)) {"
                + "    pararFrases();"
                + "    container.innerHTML = '<p class=\"vazio aguardando\">Aguardando as duas datas (De e Até) para buscar o período...</p>';"
                + "    return;"
                + "  }"
                + "  var url = '/teste/eventos/cidade/' + encodeURIComponent(nome);"
                + "  var params = [];"
                + "  if (di) params.push('dataInicio=' + di);"
                + "  if (df) params.push('dataFim=' + df);"
                + "  if (params.length) url += '?' + params.join('&');"
                + "  mostrarLoader(container, 'Consultando os logs do NPS');"
                + "  fetch(url).then(function(r) { return r.text(); }).then(function(html) {"
                + "    pararFrases();"
                + "    container.innerHTML = html;"
                + "    atualizarBadgeCache();"
                + "  }).catch(function(err) {"
                + "    pararFrases();"
                + "    container.innerHTML = '<p style=\"color:#dc2626\">Erro ao carregar: ' + err + '</p>';"
                + "  });"
                + "}"
                + "function atualizarCidade() {"
                + "  var sel = document.getElementById('seletor-cidade');"
                + "  if (!sel.value) return;"
                + "  var di = document.getElementById('data-inicio').value;"
                + "  var df = document.getElementById('data-fim').value;"
                + "  if (di || df) {"
                + "    if (!validarPeriodo()) return;"
                + "    carregarCidade(sel.value);"
                + "    return;"
                + "  }"
                + "  var container = document.getElementById('logs-container');"
                + "  mostrarLoader(container, 'Sincronizando com o servidor');"
                + "  fetch('/teste/eventos/cidade/' + encodeURIComponent(sel.value) + '/refresh', {method: 'POST'})"
                + "    .then(function(r) { return r.text(); })"
                + "    .then(function(html) {"
                + "      pararFrases();"
                + "      container.innerHTML = html;"
                + "      atualizarBadgeCache();"
                + "    }).catch(function(err) {"
                + "      pararFrases();"
                + "      container.innerHTML = '<p style=\"color:#dc2626\">Erro ao sincronizar: ' + err + '</p>';"
                + "    });"
                + "}"
                + "function recarregarSeCidadeSelecionada() {"
                + "  var sel = document.getElementById('seletor-cidade');"
                + "  if (sel.value) carregarCidade(sel.value);"
                + "}"
                + "function limparDatas() {"
                + "  document.getElementById('data-inicio').value = '';"
                + "  document.getElementById('data-fim').value = '';"
                + "  recarregarSeCidadeSelecionada();"
                + "}"
                + "function atualizarBadgeCache() {"
                + "  fetch('/teste/eventos/cache-info')"
                + "    .then(function(r) { return r.json(); })"
                + "    .then(function(data) {"
                + "      var badge = document.getElementById('cache-badge');"
                + "      if (badge) badge.textContent = data.length;"
                + "    });"
                + "}"
                + "var cacheTooltipTimeout;"
                + "function mostrarInfoCache(event) {"
                + "  var tooltip = document.getElementById('cache-tooltip');"
                + "  clearTimeout(cacheTooltipTimeout);"
                + "  fetch('/teste/eventos/cache-info')"
                + "    .then(function(r) { return r.json(); })"
                + "    .then(function(data) {"
                + "      if (data.length === 0) {"
                + "        tooltip.innerHTML = '<em>Nenhuma cidade cacheada</em>';"
                + "      } else {"
                + "        var html = '<table><tr><th>Cidade</th><th>Linhas</th><th>Ultimo log</th><th>Carregado</th></tr>';"
                + "        data.forEach(function(item) {"
                + "          var dt = new Date(item.carregadoEm);"
                + "          var dtFmt = dt.toLocaleDateString('pt-BR') + ' ' + dt.toLocaleTimeString('pt-BR');"
                + "          html += '<tr><td>' + item.cidade + '</td><td>' + item.linhas + '</td><td>' + item.ultimoTimestamp + '</td><td>' + dtFmt + '</td></tr>';"
                + "        });"
                + "        html += '</table>';"
                + "        tooltip.innerHTML = html;"
                + "      }"
                + "      tooltip.style.display = 'block';"
                + "      tooltip.style.left = event.clientX + 'px';"
                + "      tooltip.style.top = (event.clientY + 16) + 'px';"
                + "    });"
                + "}"
                + "function esconderInfoCache() {"
                + "  cacheTooltipTimeout = setTimeout(function() {"
                + "    document.getElementById('cache-tooltip').style.display = 'none';"
                + "  }, 300);"
                + "}"
                + "atualizarBadgeCache();"
                + "</script>"
                + "</body></html>";
    }

    private String paginaErro(Exception e) {
        return "<p style=\"color:#dc2626;font-weight:bold;\">Erro ao buscar logs via SSH: "
                + escapeHtml(String.valueOf(e.getMessage())) + "</p>";
    }
}
