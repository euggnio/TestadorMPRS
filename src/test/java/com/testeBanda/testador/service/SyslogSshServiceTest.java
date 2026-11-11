package com.testeBanda.testador.service;

import com.testeBanda.testador.models.Cidades;
import com.testeBanda.testador.repository.CidadesRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;

class SyslogSshServiceTest {

    private SyslogSshService service;

    @BeforeEach
    void setUp() {
        service = new SyslogSshService(null);
    }

    /** Servico com stub de SSH e repo mockado (testes de fluxo). */
    private static SyslogSshService servicoComStub(CidadesRepository repo,
                                                   List<String> resposta,
                                                   boolean falhar) {
        return new SyslogSshService(repo) {
            @Override
            List<String> executarSsh(String comandoRemoto) throws Exception {
                if (falhar) throw new RuntimeException("Falha ao executar SSH (exit=255)");
                return new ArrayList<>(resposta);
            }
        };
    }

    private static CidadesRepository repoCidade(String nome, String ip) {
        Cidades c = new Cidades();
        c.nome = nome;
        c.ip = ip;
        CidadesRepository repo = Mockito.mock(CidadesRepository.class);
        Mockito.when(repo.findById(anyString())).thenReturn(Optional.of(c));
        return repo;
    }

    // ---------------------------------------------------------------
    // Validacao de periodo
    // ---------------------------------------------------------------

    @Test
    @DisplayName("3.1 - Periodo de 31 dias inclusivo e aceito")
    void validarPeriodo_31DiasInclusivo_aceito() {
        assertDoesNotThrow(() ->
                SyslogSshService.validarPeriodo("2025-08-01", "2025-08-31"));
    }

    @Test
    @DisplayName("3.2 - Periodo de 32 dias e rejeitado")
    void validarPeriodo_32Dias_rejeitado() {
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () ->
                SyslogSshService.validarPeriodo("2025-08-01", "2025-09-01"));
        assertTrue(ex.getMessage().contains("31 dias"));
    }

    @Test
    @DisplayName("3.3 - Data inicial posterior a final e rejeitada")
    void validarPeriodo_dataInicialPosterior_rejeitado() {
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () ->
                SyslogSshService.validarPeriodo("2025-09-01", "2025-08-01"));
        assertTrue(ex.getMessage().contains("posterior"));
    }

    @Test
    @DisplayName("3.4 - Sem datas nao valida nada")
    void validarPeriodo_semDatas_naoLanca() {
        assertDoesNotThrow(() -> SyslogSshService.validarPeriodo(null, null));
    }

    @Test
    @DisplayName("3.5 - Apenas data inicial tratada como dia unico")
    void validarPeriodo_apenasDataInicial_aceito() {
        assertDoesNotThrow(() -> SyslogSshService.validarPeriodo("2025-08-15", null));
    }

    @Test
    @DisplayName("3.6 - Apenas data final tratada como dia unico")
    void validarPeriodo_apenasDataFinal_aceito() {
        assertDoesNotThrow(() -> SyslogSshService.validarPeriodo(null, "2025-08-15"));
    }

    @Test
    @DisplayName("3.7 - Virada de ano: 28/12 a 05/01 = 9 dias, aceito")
    void validarPeriodo_viradaAno_aceito() {
        assertDoesNotThrow(() ->
                SyslogSshService.validarPeriodo("2025-12-28", "2026-01-05"));
    }

    @Test
    @DisplayName("3.8 - Exato 31 dias cruzando mes: 16/08 a 15/09")
    void validarPeriodo_31DiasCruzandoMes_aceito() {
        assertDoesNotThrow(() ->
                SyslogSshService.validarPeriodo("2025-08-16", "2025-09-15"));
    }

    // ---------------------------------------------------------------
    // Selecao de meses / arquivos
    // ---------------------------------------------------------------

    @Test
    @DisplayName("4.1 - Range de um dia gera o dia + dia seguinte (rotacao 06:40)")
    void calcularDiasRange_diaUnico() {
        List<String> dias = SyslogSshService.calcularDiasRange("2025-08-26", "2025-08-26");
        assertEquals(List.of("20250826", "20250827"), dias);
    }

    @Test
    @DisplayName("4.2 - Range dentro do mesmo mes: ini ate fim+1")
    void calcularDiasRange_mesmoMes() {
        List<String> dias = SyslogSshService.calcularDiasRange("2025-08-10", "2025-08-20");
        assertEquals(12, dias.size());
        assertEquals("20250810", dias.get(0));
        assertEquals("20250821", dias.get(dias.size() - 1));
    }

    @Test
    @DisplayName("4.3 - Range cruzando mes cobre os dois meses + dia seguinte")
    void calcularDiasRange_cruzandoMes() {
        List<String> dias = SyslogSshService.calcularDiasRange("2025-08-28", "2025-09-05");
        assertEquals(10, dias.size());
        assertEquals("20250828", dias.get(0));
        assertEquals("20250906", dias.get(dias.size() - 1));
        assertTrue(dias.contains("20250901"));
    }

    @Test
    @DisplayName("4.4 - Range cruzando ano cobre os dois anos")
    void calcularDiasRange_cruzandoAno() {
        List<String> dias = SyslogSshService.calcularDiasRange("2025-12-28", "2026-01-05");
        assertEquals(10, dias.size());
        assertEquals("20251228", dias.get(0));
        assertEquals("20260106", dias.get(dias.size() - 1));
        assertTrue(dias.contains("20260101"));
    }

    @Test
    @DisplayName("4.5 - Fim de mes inclui arquivo do dia seguinte (gap da rotacao)")
    void calcularDiasRange_fimDeMes_incluiDiaSeguinteNoMesSeguinte() {
        List<String> dias = SyslogSshService.calcularDiasRange("2026-09-01", "2026-09-30");
        // Sem 20261001 a tarde/noite de 30/09 ficaria fora (arquivo criado em 01/10)
        assertTrue(dias.contains("20260901"));
        assertTrue(dias.contains("20260930"));
        assertTrue(dias.contains("20261001"));
    }

    // ---------------------------------------------------------------
    // Filtro de subnet (grep validado no servidor)
    // ---------------------------------------------------------------

    @Test
    @DisplayName("5.1 - extrairSubnet retorna os tres primeiros octetos")
    void extrairSubnet_tresOctetos() {
        assertEquals("172.17.178", service.extrairSubnet("172.17.178.5"));
        assertEquals("172.17.79", service.extrairSubnet("172.17.79.200"));
    }

    @Test
    @DisplayName("5.2 - extrairSubnet rejeita IP nulo ou incompleto")
    void extrairSubnet_invalido() {
        assertNull(service.extrairSubnet(null));
        assertNull(service.extrairSubnet(""));
        assertNull(service.extrairSubnet("172.17"));
    }

    @Test
    @DisplayName("5.3 - Filtro grep: pontos escapados, sem ponto extra, Wireless depois")
    void montarFiltroGrep_formato() {
        // Forma validada manualmente: grep "172\.17\.178.*Wireless"
        assertEquals("grep '172\\.17\\.178.*Wireless'",
                service.montarFiltroGrep("172.17.178"));
    }

    @Test
    @DisplayName("5.4 - Filtro grep nao tem prefixo /t nem --color")
    void montarFiltroGrep_semPrefixoNemColor() {
        String filtro = service.montarFiltroGrep("172.17.79");
        assertFalse(filtro.contains("/t."));
        assertFalse(filtro.contains("--color"));
    }

    // ---------------------------------------------------------------
    // Comando SSH - estrutura
    // ---------------------------------------------------------------

    @Test
    @DisplayName("6.1 - Comando do dia atual emite marcador e nao usa awk/sort")
    void montarComandoDiaAtual() {
        String cmd = service.montarComandoDiaAtual("172.17.79");
        assertTrue(cmd.contains("cd /var/log/syslogcentral"));
        assertTrue(cmd.contains("@@HOJE="));                 // marcador do dia (servidor)
        assertTrue(cmd.contains("date +%F"));
        assertTrue(cmd.contains("all.log-$ANOMES*.gz"));      // glob com curinga
        assertTrue(cmd.contains("cat NPS*/all.log"));
        assertTrue(cmd.contains("@@"));                       // tag de origem
        assertTrue(cmd.contains("grep '172\\.17\\.79.*Wireless'"));
        assertFalse(cmd.contains("awk"));                     // filtro de data no Java
        assertFalse(cmd.contains("sort"));
        assertFalse(cmd.contains("--color"));
    }

    @Test
    @DisplayName("6.2 - Sync leve le apenas mes atual (.gz + all.log)")
    void montarComandoSyncLeve() {
        String cmd = service.montarComandoSyncLeve("172.17.79");
        assertTrue(cmd.contains("date +%Y%m"));
        assertTrue(cmd.contains("all.log-$ANOMES*.gz"));
        assertTrue(cmd.contains("cat NPS*/all.log"));
        assertFalse(cmd.contains("1 month ago")); // nao le mes anterior
    }

    @Test
    @DisplayName("6.3 - Sync completa le mes anterior + atual + all.log")
    void montarComandoSyncCompleta() {
        String cmd = service.montarComandoSyncCompleta("172.17.79");
        assertTrue(cmd.contains("date -d '1 month ago'"));
        assertTrue(cmd.contains("all.log-$MES_ANTERIOR*.gz"));
        assertTrue(cmd.contains("all.log-$MES_ATUAL*.gz"));
        assertTrue(cmd.contains("cat NPS*/all.log"));
    }

    @Test
    @DisplayName("6.4 - Range comeca com cd para BASE_DIR")
    void montarComandoRange_comecaComCd() {
        String cmd = service.montarComandoRange("172.17.79", "2025-08-28", "2025-09-05");
        assertTrue(cmd.startsWith("cd /var/log/syslogcentral"));
    }

    @Test
    @DisplayName("6.5 - Range gera zcat por dia, incluindo o dia seguinte ao fim")
    void montarComandoRange_doisMeses_zcatPorDia() {
        String cmd = service.montarComandoRange("172.17.79", "2025-08-28", "2025-09-05");
        assertTrue(cmd.contains("zcat NPS*/all.log-20250828*.gz"));
        assertTrue(cmd.contains("zcat NPS*/all.log-20250905*.gz"));
        // Dia seguinte ao fim: cobre 06:40 ate 24:00 do ultimo dia
        assertTrue(cmd.contains("zcat NPS*/all.log-20250906*.gz"));
        // Tag injetada por arquivo (mes do arquivo)
        assertTrue(cmd.contains("@@202508"));
        assertTrue(cmd.contains("@@202509"));
        // Sem filtro de data no servidor
        assertFalse(cmd.contains("awk"));
    }

    @Test
    @DisplayName("6.6 - Range de um mes so: zcat dos dias do mes, sem mes seguinte")
    void montarComandoRange_mesUnico_zcatPorDia() {
        String cmd = service.montarComandoRange("172.17.79", "2025-08-10", "2025-08-20");
        assertTrue(cmd.contains("zcat NPS*/all.log-20250810*.gz"));
        assertTrue(cmd.contains("zcat NPS*/all.log-20250821*.gz"));
        assertFalse(cmd.contains("all.log-202509"));
    }

    // ---------------------------------------------------------------
    // Tags e remocao de tag
    // ---------------------------------------------------------------

    @Test
    @DisplayName("7.1 - extrairTag retorna YYYYMM do sufixo")
    void extrairTag() {
        String linha = "Aug 26 08:03:55 host proc[123] 4123 evento @@202508";
        assertEquals("202508", SyslogSshService.extrairTag(linha));
    }

    @Test
    @DisplayName("7.2 - extrairTag retorna null sem tag")
    void extrairTag_semTag() {
        String linha = "Aug 26 08:03:55 host proc[123] 4123 evento";
        assertNull(SyslogSshService.extrairTag(linha));
    }

    @Test
    @DisplayName("7.3 - removerTag remove o sufixo")
    void removerTag() {
        String linha = "Aug 26 08:03:55 host proc[123] 4123 evento @@202508";
        assertEquals("Aug 26 08:03:55 host proc[123] 4123 evento",
                SyslogSshService.removerTag(linha));
    }

    @Test
    @DisplayName("7.4 - removerTag preserva linha sem tag")
    void removerTag_semTag() {
        String linha = "Aug 26 08:03:55 host proc[123] 4123 evento";
        assertEquals(linha, SyslogSshService.removerTag(linha));
    }

    // ---------------------------------------------------------------
    // Ordenacao cronologica
    // ---------------------------------------------------------------

    @Test
    @DisplayName("8.1 - paraDataCompleta usa tag para definir o ano")
    void paraDataCompleta_usaTagParaAno() {
        String linha = "Aug 26 08:03:55 host proc[123] 4123 evento @@202408";
        LocalDateTime dt = service.paraDataCompleta(linha);
        assertEquals(2024, dt.getYear());
        assertEquals(8, dt.getMonthValue());
        assertEquals(26, dt.getDayOfMonth());
        assertEquals(8, dt.getHour());
    }

    @Test
    @DisplayName("8.2 - Linha stale de ano anterior e corrigida pela tag")
    void paraDataCompleta_staleDeAnoAnterior() {
        // Tag diz 202601 (jan/2026), linha diz Dec 28 -> deve ser 2025
        String linha = "Dec 28 10:00:00 host proc[123] 4123 evento @@202601";
        LocalDateTime dt = service.paraDataCompleta(linha);
        assertEquals(2025, dt.getYear());
        assertEquals(12, dt.getMonthValue());
    }

    @Test
    @DisplayName("8.3 - Linha invalida retorna LocalDateTime.MAX")
    void paraDataCompleta_linhaInvalida() {
        LocalDateTime dt = service.paraDataCompleta("linha que nao casa com o pattern");
        assertEquals(LocalDateTime.MAX, dt);
    }

    @Test
    @DisplayName("8.4 - Ordem cronologica: Aug 2 antes de Aug 10")
    void ordenacao_cronologica() {
        // Sem sort lexicografico, "Aug 2" > "Aug 10" em string
        List<String> linhas = List.of(
                "Aug 10 08:00:00 host proc[1] 100 evt @@202508",
                "Aug 2 08:00:00 host proc[1] 100 evt @@202508"
        );
        List<String> ordenadas = new ArrayList<>(linhas);
        ordenadas.sort(java.util.Comparator.comparing(service::paraDataCompleta));

        assertTrue(service.paraDataCompleta(ordenadas.get(0))
                .isBefore(service.paraDataCompleta(ordenadas.get(1))));
        assertTrue(ordenadas.get(0).contains("Aug 2 "));
    }

    @Test
    @DisplayName("8.5 - Ordem cronologica cruzando ano: Dec 2025 antes de Jan 2026")
    void ordenacao_cruzandoAno() {
        List<String> linhas = List.of(
                "Jan 3 08:00:00 host proc[1] 100 evt @@202601",
                "Dec 28 08:00:00 host proc[1] 100 evt @@202512"
        );
        List<String> ordenadas = new ArrayList<>(linhas);
        ordenadas.sort(java.util.Comparator.comparing(service::paraDataCompleta));

        assertTrue(service.paraDataCompleta(ordenadas.get(0))
                .isBefore(service.paraDataCompleta(ordenadas.get(1))));
        assertTrue(ordenadas.get(0).contains("Dec 28"));
    }

    // ---------------------------------------------------------------
    // Cache - dedup por conteudo
    // ---------------------------------------------------------------

    @Test
    @DisplayName("9.1 - Linhas diferentes com mesmo timestamp sao mantidas")
    void sincronizarCache_mesmoTimestamp_conteudoDiferente() {
        SyslogSshService.CacheEntry cache = new SyslogSshService.CacheEntry(List.of(
                "Aug 26 10:00:00 host proc[1] 100 eventoA @@202508"
        ));

        List<String> novas = List.of(
                "Aug 26 10:00:00 host proc[1] 100 eventoB @@202508"  // mesmo ts, conteudo diferente
        );
        service.sincronizarCache(cache, novas);

        assertEquals(2, cache.linhas.size());
        assertEquals(1, cache.contagem.get("Aug 26 10:00:00 host proc[1] 100 eventoA"));
        assertEquals(1, cache.contagem.get("Aug 26 10:00:00 host proc[1] 100 eventoB"));
    }

    @Test
    @DisplayName("9.2 - Conteudo identico duplicado por rotacao e deduplicado")
    void sincronizarCache_conteudoIdentico_rotacao() {
        SyslogSshService.CacheEntry cache = new SyslogSshService.CacheEntry(List.of(
                "Aug 26 10:00:00 host proc[1] 100 evento @@202508"
        ));

        // Mesma linha vem do .gz e do all.log (sobreposicao de rotacao)
        List<String> novas = List.of(
                "Aug 26 10:00:00 host proc[1] 100 evento @@202508",
                "Aug 26 10:00:00 host proc[1] 100 evento @@202510"
        );
        service.sincronizarCache(cache, novas);

        // Apenas 1 copia no cache (dedup por conteudo limpo)
        assertEquals(1, cache.linhas.size());
        assertEquals(1, cache.contagem.get("Aug 26 10:00:00 host proc[1] 100 evento"));
    }

    @Test
    @DisplayName("9.3 - Linhas byte-a-byte identicas sao o mesmo evento (estabilidade)")
    void sincronizarCache_eventosLegitimos_identicos() {
        SyslogSshService.CacheEntry cache = new SyslogSshService.CacheEntry(List.of(
                "Aug 26 10:00:00 host proc[1] 100 evento @@202508"
        ));

        // Mesma linha identica reaparece duplicada na resposta do servidor
        List<String> novas = List.of(
                "Aug 26 10:00:00 host proc[1] 100 evento @@202508",
                "Aug 26 10:00:00 host proc[1] 100 evento @@202508"
        );
        service.sincronizarCache(cache, novas);

        // Estavel: ja conhecida no cache e duplicata interna -> nenhuma nova copia
        assertEquals(1, cache.linhas.size());
        assertEquals(1, cache.contagem.get("Aug 26 10:00:00 host proc[1] 100 evento"));
    }

    @Test
    @DisplayName("9.4 - Linha ja conhecida nao e duplicada")
    void sincronizarCache_linhaConhecida_naoDuplica() {
        SyslogSshService.CacheEntry cache = new SyslogSshService.CacheEntry(List.of(
                "Aug 26 10:00:00 host proc[1] 100 evento @@202508"
        ));

        // Mesma linha retorna do servidor (sync normal)
        List<String> novas = List.of(
                "Aug 26 10:00:00 host proc[1] 100 evento @@202508"
        );
        service.sincronizarCache(cache, novas);

        assertEquals(1, cache.linhas.size());
    }

    @Test
    @DisplayName("9.5 - Linhas novas sao incorporadas e cache ordenado")
    void sincronizarCache_linhasNovas_incorporadas() {
        SyslogSshService.CacheEntry cache = new SyslogSshService.CacheEntry(List.of(
                "Aug 26 10:00:00 host proc[1] 100 evt1 @@202508"
        ));

        List<String> novas = List.of(
                "Aug 26 09:00:00 host proc[1] 100 evt0 @@202508",  // mais antigo
                "Aug 26 11:00:00 host proc[1] 100 evt2 @@202508"   // mais novo
        );
        service.sincronizarCache(cache, novas);

        assertEquals(3, cache.linhas.size());
        // Deve estar ordenado cronologicamente
        assertTrue(service.paraDataCompleta(cache.linhas.get(0))
                .isBefore(service.paraDataCompleta(cache.linhas.get(1))));
        assertTrue(service.paraDataCompleta(cache.linhas.get(1))
                .isBefore(service.paraDataCompleta(cache.linhas.get(2))));
    }

    @Test
    @DisplayName("9.6 - Sincronizacao sem linhas novas nao modifica cache")
    void sincronizarCache_semNovas_cacheInalterado() {
        List<String> originais = List.of(
                "Aug 26 10:00:00 host proc[1] 100 evt @@202508"
        );
        SyslogSshService.CacheEntry cache = new SyslogSshService.CacheEntry(originais);
        java.time.Instant carregadoEmAntes = cache.carregadoEm;

        service.sincronizarCache(cache, List.of(
                "Aug 26 10:00:00 host proc[1] 100 evt @@202508"
        ));

        assertEquals(1, cache.linhas.size());
        assertEquals(carregadoEmAntes, cache.carregadoEm); // nao modificou
        assertNotNull(cache.ultimaVerificacao);            // mas registrou verificacao
    }

    @Test
    @DisplayName("9.7 - Ultimo timestamp calculado ignora linhas invalidas")
    void calcularUltimoTimestamp_ignoraInvalidas() {
        SyslogSshService.CacheEntry cache = new SyslogSshService.CacheEntry(List.of(
                "Aug 26 10:00:00 host proc[1] 100 evt @@202508",
                "linha invalida sem pattern"
        ));
        String ts = service.calcularUltimoTimestamp(cache);
        assertEquals("Aug 26 10:00:00", ts);
    }

    // ---------------------------------------------------------------
    // Cache - consulta historica nao altera cache
    // ---------------------------------------------------------------

    @Test
    @DisplayName("10.1 - CacheEntry inicializada corretamente")
    void cacheEntry_inicializacao() {
        List<String> linhas = List.of(
                "Aug 26 10:00:00 host proc[1] 100 evt1 @@202508",
                "Aug 26 11:00:00 host proc[1] 100 evt2 @@202508"
        );
        SyslogSshService.CacheEntry cache = new SyslogSshService.CacheEntry(linhas);

        assertEquals(2, cache.linhas.size());
        assertEquals(2, cache.contagem.size());
        assertEquals(1, cache.contagem.get("Aug 26 10:00:00 host proc[1] 100 evt1"));
        assertNotNull(cache.carregadoEm);
        assertNotNull(cache.ultimaVerificacao);
    }

    @Test
    @DisplayName("10.2 - CacheEntry com linhas duplicadas conta corretamente")
    void cacheEntry_linhasDuplicadas() {
        List<String> linhas = List.of(
                "Aug 26 10:00:00 host proc[1] 100 evt @@202508",
                "Aug 26 10:00:00 host proc[1] 100 evt @@202510"
        );
        SyslogSshService.CacheEntry cache = new SyslogSshService.CacheEntry(linhas);

        // Tags diferentes mas conteudo limpo igual -> contagem 2
        assertEquals(2, cache.linhas.size());
        assertEquals(2, cache.contagem.get("Aug 26 10:00:00 host proc[1] 100 evt"));
    }

    // ---------------------------------------------------------------
    // Cenarios de integracao de comando
    // ---------------------------------------------------------------

    @Test
    @DisplayName("11.1 - Range SEMPRE inclui all.log (nao presume mes corrente)")
    void montarComandoRange_periodoPassado_incluiAllLog() {
        String cmd = service.montarComandoRange("172.17.79", "2020-01-10", "2020-01-20");
        assertTrue(cmd.contains("zcat NPS*/all.log-20200110*.gz"));
        assertTrue(cmd.contains("zcat NPS*/all.log-20200121*.gz"));
        // all.log sempre presente: filtragem de data e feita no Java
        assertTrue(cmd.contains("cat NPS*/all.log"));
    }

    @Test
    @DisplayName("11.2 - Comando de range mantem filtros de subnet e Wireless")
    void montarComandoRange_filtrosPreservados() {
        String cmd = service.montarComandoRange("172.17.79", "2025-08-10", "2025-08-20");
        assertTrue(cmd.contains("grep '172\\.17\\.79.*Wireless'"));
        assertTrue(cmd.contains("LC_ALL=C sed"));
    }

    @Test
    @DisplayName("11.3 - Todos os comandos contem filtro subnet+Wireless")
    void todosComandos_filtroSubnetWireless() {
        String sub = "172.17.79";
        String esperado = "grep '172\\.17\\.79.*Wireless'";

        assertTrue(service.montarComandoDiaAtual(sub).contains(esperado));
        assertTrue(service.montarComandoSyncLeve(sub).contains(esperado));
        assertTrue(service.montarComandoSyncCompleta(sub).contains(esperado));
        assertTrue(service.montarComandoRange(sub, "2025-08-01", "2025-08-31").contains(esperado));
    }

    @Test
    @DisplayName("11.4 - Todos os comandos comecam com cd BASE_DIR")
    void todosComandos_cdBaseDir() {
        String sub = "172.17.79";

        assertTrue(service.montarComandoDiaAtual(sub).startsWith("cd /var/log/syslogcentral"));
        assertTrue(service.montarComandoSyncLeve(sub).startsWith("cd /var/log/syslogcentral"));
        assertTrue(service.montarComandoSyncCompleta(sub).startsWith("cd /var/log/syslogcentral"));
        assertTrue(service.montarComandoRange(sub, "2025-08-01", "2025-08-31")
                .startsWith("cd /var/log/syslogcentral"));
    }

    @Test
    @DisplayName("11.5 - Nenhum comando usa sort, sed G ou --color na saida")
    void todosComandos_semSortNemColor() {
        String sub = "172.17.79";

        assertFalse(service.montarComandoDiaAtual(sub).contains("sort"));
        assertFalse(service.montarComandoSyncLeve(sub).contains("sort"));
        assertFalse(service.montarComandoSyncCompleta(sub).contains("sort"));
        assertFalse(service.montarComandoRange(sub, "2025-08-01", "2025-08-31").contains("sort"));
        assertFalse(service.montarComandoDiaAtual(sub).contains("--color"));
        assertFalse(service.montarComandoRange(sub, "2025-08-01", "2025-08-31").contains("sed G"));
    }

    @Test
    @DisplayName("11.6 - grep sem match nao e falha: comando termina com || true")
    void comandos_tratamGrepVazioComoSucesso() {
        String sub = "172.17.79";

        assertTrue(service.montarComandoDiaAtual(sub).endsWith("|| true"));
        assertTrue(service.montarComandoSyncLeve(sub).endsWith("|| true"));
        assertTrue(service.montarComandoSyncCompleta(sub).endsWith("|| true"));
        assertTrue(service.montarComandoRange(sub, "2025-08-01", "2025-08-31").endsWith("|| true"));
    }

    // ---------------------------------------------------------------
    // Marcador do dia e filtro de periodo no Java
    // ---------------------------------------------------------------

    @Test
    @DisplayName("12.1 - extrairMarcadorHoje le a data emitida pelo servidor")
    void extrairMarcadorHoje_presente() {
        List<String> linhas = List.of(
                "@@HOJE=2026-10-01",
                "Oct 1 10:00:00 host proc[1] 100 evento @@202610");
        assertEquals(LocalDate.of(2026, 10, 1), SyslogSshService.extrairMarcadorHoje(linhas));
    }

    @Test
    @DisplayName("12.2 - extrairMarcadorHoje retorna null quando ausente")
    void extrairMarcadorHoje_ausente() {
        List<String> linhas = List.of("Oct 1 10:00:00 host proc[1] 100 evento @@202610");
        assertNull(SyslogSshService.extrairMarcadorHoje(linhas));
    }

    @Test
    @DisplayName("12.3 - semMarcador remove apenas a linha de controle")
    void semMarcador_removeControle() {
        List<String> linhas = List.of(
                "@@HOJE=2026-10-01",
                "Oct 1 10:00:00 host proc[1] 100 evento @@202610");
        List<String> limpas = SyslogSshService.semMarcador(linhas);
        assertEquals(1, limpas.size());
        assertTrue(limpas.get(0).contains("evento"));
    }

    @Test
    @DisplayName("12.4 - filtrarPorPeriodo: dia unico mantem so o dia")
    void filtrarPorPeriodo_diaUnico() {
        List<String> linhas = List.of(
                "Aug 10 08:00:00 host proc[1] 100 evtDia10 @@202508",
                "Aug 11 08:00:00 host proc[1] 100 evtDia11 @@202508",
                "Aug 9 08:00:00 host proc[1] 100 evtDia9 @@202508"
        );
        List<String> r = service.filtrarPorPeriodo(linhas,
                LocalDate.parse("2025-08-10"), LocalDate.parse("2025-08-10"));
        assertEquals(1, r.size());
        assertTrue(r.get(0).contains("evtDia10"));
    }

    @Test
    @DisplayName("12.5 - filtrarPorPeriodo: intervalo inclusivo com extremos")
    void filtrarPorPeriodo_inclusivo() {
        List<String> linhas = List.of(
                "Aug 10 08:00:00 host proc[1] 100 ini @@202508",
                "Aug 20 08:00:00 host proc[1] 100 fim @@202508",
                "Aug 21 08:00:00 host proc[1] 100 fora @@202508"
        );
        List<String> r = service.filtrarPorPeriodo(linhas,
                LocalDate.parse("2025-08-10"), LocalDate.parse("2025-08-20"));
        assertEquals(2, r.size());
    }

    @Test
    @DisplayName("12.6 - filtrarPorPeriodo: cruzamento de mes com tags corretas")
    void filtrarPorPeriodo_cruzandoMes() {
        List<String> linhas = List.of(
                "Aug 31 23:00:00 host proc[1] 100 ultimoDeAgosto @@202508",
                "Sep 1 00:30:00 host proc[1] 100 primeiroDeSetembro @@202509",
                "Sep 6 08:00:00 host proc[1] 100 foraDoFim @@202509"
        );
        List<String> r = service.filtrarPorPeriodo(linhas,
                LocalDate.parse("2025-08-28"), LocalDate.parse("2025-09-05"));
        assertEquals(2, r.size());
    }

    @Test
    @DisplayName("12.7 - filtrarPorPeriodo: virada de ano usa o ano da tag")
    void filtrarPorPeriodo_viradaAno() {
        List<String> linhas = List.of(
                "Dec 31 23:00:00 host proc[1] 100 anoVelho @@202512",
                "Jan 1 00:30:00 host proc[1] 100 anoNovo @@202601",
                "Jan 6 08:00:00 host proc[1] 100 fora @@202601"
        );
        List<String> r = service.filtrarPorPeriodo(linhas,
                LocalDate.parse("2025-12-28"), LocalDate.parse("2026-01-05"));
        assertEquals(2, r.size());
    }

    @Test
    @DisplayName("12.8 - filtrarPorPeriodo: linha sem data confiavel e descartada")
    void filtrarPorPeriodo_linhaInvalidaDescartada() {
        List<String> linhas = List.of(
                "linha sem timestamp valido",
                "Aug 10 08:00:00 host proc[1] 100 evt @@202508"
        );
        List<String> r = service.filtrarPorPeriodo(linhas,
                LocalDate.parse("2025-08-01"), LocalDate.parse("2025-08-31"));
        assertEquals(1, r.size());
        assertTrue(r.get(0).contains("evt"));
    }

    @Test
    @DisplayName("12.9 - filtrarPorPeriodo nao exige formato HEADER_PATTERN completo")
    void filtrarPorPeriodo_linhaForaDoHeaderMasComTimestamp() {
        // Formato real "Jul  7 19:02:05 NPS1 ..." pode nao casar o HEADER_PATTERN
        // completo; o filtro de data usa apenas o prefixo de timestamp.
        List<String> linhas = List.of(
                "Jul  7 19:02:05 qualquer coisa que nao casa o header @@202507");
        List<String> r = service.filtrarPorPeriodo(linhas,
                LocalDate.parse("2025-07-07"), LocalDate.parse("2025-07-07"));
        assertEquals(1, r.size());
    }

    // ---------------------------------------------------------------
    // Dedup entre fontes (.gz x all.log) no resultado de range
    // ---------------------------------------------------------------

    @Test
    @DisplayName("13.1 - dedupLimpo remove duplicata entre fontes preservando a 1a")
    void dedupLimpo_duplicataEntreFontes() {
        List<String> linhas = List.of(
                "Aug 10 08:00:00 host proc[1] 100 evt @@202508", // do .gz
                "Aug 10 08:00:00 host proc[1] 100 evt @@202508"  // igual, do all.log
        );
        List<String> r = SyslogSshService.dedupLimpo(linhas);
        assertEquals(1, r.size());
    }

    @Test
    @DisplayName("13.2 - dedupLimpo nao remove eventos diferentes")
    void dedupLimpo_eventosDiferentes() {
        List<String> linhas = List.of(
                "Aug 10 08:00:00 host proc[1] 100 evtA @@202508",
                "Aug 10 08:00:00 host proc[1] 100 evtB @@202508"
        );
        assertEquals(2, SyslogSshService.dedupLimpo(linhas).size());
    }

    // ---------------------------------------------------------------
    // Fluxos: vazia x falha, cache, consulta historica
    // ---------------------------------------------------------------

    @Test
    @DisplayName("14.1 - Saida vazia NAO e falha: mostra 'Nenhum registro'")
    void fluxo_saidaVazia_naoERro() {
        CidadesRepository repo = repoCidade("Teste", "172.17.79.5");
        // SSH ok, porem sem registros (grep nao achou)
        SyslogSshService s = servicoComStub(repo, List.of("@@HOJE=2026-10-01"), false);

        String html = s.buscarLogsPorCidade("Teste", null, null);

        assertTrue(html.contains("Nenhum registro encontrado"), html);
        assertFalse(html.contains("Erro ao buscar logs"), html);
    }

    @Test
    @DisplayName("14.2 - Falha SSH sem cache mostra pagina de erro")
    void fluxo_falhaSshSemCache_erro() {
        CidadesRepository repo = repoCidade("Teste", "172.17.79.5");
        SyslogSshService s = servicoComStub(repo, List.of(), true);

        String html = s.buscarLogsPorCidade("Teste", null, null);

        assertTrue(html.contains("Erro ao buscar logs"), html);
        assertFalse(html.contains("Nenhum registro"), html);
    }

    @Test
    @DisplayName("14.3 - Primeira consulta exibe apenas o dia do marcador do servidor")
    void fluxo_primeiraConsulta_filtraDiaDoMarcador() {
        CidadesRepository repo = repoCidade("Teste", "172.17.79.5");
        String hoje = LocalDate.now().toString();
        String mesTag = hoje.substring(0, 7).replace("-", "");
        String[] partes = hoje.split("-");
        String mesAbrev = mesAbrev(Integer.parseInt(partes[1]));
        // Linha de HOJE e linha de ONTEM (mesmo mes)
        String ontem = String.format("%s %d 10:00:00 host proc[1] 100 eventoOntem @@%s",
                mesAbrev, Integer.parseInt(partes[2]) - 1 > 0 ? Integer.parseInt(partes[2]) - 1 : 1, mesTag);
        String hojeLinha = String.format("%s %d 11:00:00 host proc[1] 100 eventoHoje @@%s",
                mesAbrev, Integer.parseInt(partes[2]), mesTag);

        SyslogSshService s = servicoComStub(repo,
                List.of("@@HOJE=" + hoje, ontem, hojeLinha), false);

        String html = s.buscarLogsPorCidade("Teste", null, null);

        assertTrue(html.contains("eventoHoje"), "dia de hoje deveria aparecer: " + html);
        if (Integer.parseInt(partes[2]) > 1) {
            assertFalse(html.contains("eventoOntem"), "dia anterior nao deveria aparecer");
        }
    }

    @Test
    @DisplayName("14.4 - Falha SSH com cache existente preserva o cache")
    void fluxo_falhaSsh_comCachePreservado() {
        CidadesRepository repo = repoCidade("Teste", "172.17.79.5");
        String hoje = LocalDate.now().toString();
        String[] partes = hoje.split("-");
        String mesTag = hoje.substring(0, 7).replace("-", "");
        String mesAbrev = mesAbrev(Integer.parseInt(partes[1]));
        String hojeLinha = String.format("%s %d 11:00:00 host proc[1] 100 eventoHoje @@%s",
                mesAbrev, Integer.parseInt(partes[2]), mesTag);

        // 1a consulta ok (popula cache)
        SyslogSshService s = servicoComStub(repo,
                List.of("@@HOJE=" + hoje, hojeLinha), false);
        String html1 = s.buscarLogsPorCidade("Teste", null, null);
        assertTrue(html1.contains("eventoHoje"));
        assertEquals(1, s.infosCache().size());
        int linhasAntes = (int) s.infosCache().get(0).get("linhas");

        // 2a consulta: SSH falha -> cache preservado, registros continuam
        SyslogSshService s2 = servicoComStub(repo, List.of(), true);
        // transfere o cache da 1a instancia para a 2a (mesmo estado real)
        s2.cachePorCidade.putAll(s.cachePorCidade);

        String html2 = s2.buscarLogsPorCidade("Teste", null, null);

        assertFalse(html2.contains("Erro ao buscar logs"),
                "falha com cache nao deveria virar erro: " + html2);
        assertTrue(html2.contains("eventoHoje"), html2);
        assertEquals(linhasAntes, s2.infosCache().get(0).get("linhas"));
    }

    @Test
    @DisplayName("14.5 - Consulta historica NAO altera o cache incremental")
    void fluxo_consultaHistorica_naoAlteraCache() {
        CidadesRepository repo = repoCidade("Teste", "172.17.79.5");
        String hoje = LocalDate.now().toString();
        String[] partes = hoje.split("-");
        String mesTag = hoje.substring(0, 7).replace("-", "");
        String mesAbrev = mesAbrev(Integer.parseInt(partes[1]));
        String hojeLinha = String.format("%s %d 11:00:00 host proc[1] 100 eventoHoje @@%s",
                mesAbrev, Integer.parseInt(partes[2]), mesTag);

        SyslogSshService s = servicoComStub(repo,
                List.of("@@HOJE=" + hoje, hojeLinha), false);
        s.buscarLogsPorCidade("Teste", null, null);

        // Snapshot do cache antes da consulta historica
        var antes = s.infosCache().get(0);
        int linhasAntes = (int) antes.get("linhas");
        var carregadoAntes = antes.get("carregadoEm");

        // Consulta historica: retorna registros do periodo mas nao toca no cache
        SyslogSshService sComRange = new SyslogSshService(repo) {
            @Override
            List<String> executarSsh(String comandoRemoto) throws Exception {
                // Resposta de range: linha de agosto/2025 com tag do arquivo
                return new ArrayList<>(List.of(
                        "Aug 10 10:00:00 host proc[1] 100 eventoHistorico @@202508"));
            }
        };
        sComRange.cachePorCidade.putAll(s.cachePorCidade);

        String html = sComRange.buscarLogsPorCidade("Teste", "2025-08-10", "2025-08-10");
        assertTrue(html.contains("eventoHistorico"), html);

        // Cache intacto (nenhuma linha nova incorporada)
        assertEquals(linhasAntes, sComRange.infosCache().get(0).get("linhas"));
        assertEquals(carregadoAntes, sComRange.infosCache().get(0).get("carregadoEm"));
    }

    @Test
    @DisplayName("14.6 - Consulta historica com falha SSH nao modifica o cache")
    void fluxo_consultaHistorica_falhaNaoModificaCache() {
        CidadesRepository repo = repoCidade("Teste", "172.17.79.5");
        String hoje = LocalDate.now().toString();
        String[] partes = hoje.split("-");
        String mesTag = hoje.substring(0, 7).replace("-", "");
        String mesAbrev = mesAbrev(Integer.parseInt(partes[1]));
        String hojeLinha = String.format("%s %d 11:00:00 host proc[1] 100 eventoHoje @@%s",
                mesAbrev, Integer.parseInt(partes[2]), mesTag);

        SyslogSshService s = servicoComStub(repo,
                List.of("@@HOJE=" + hoje, hojeLinha), false);
        s.buscarLogsPorCidade("Teste", null, null);

        SyslogSshService sFalha = servicoComStub(repo, List.of(), true);
        sFalha.cachePorCidade.putAll(s.cachePorCidade);

        String html = sFalha.buscarLogsPorCidade("Teste", "2025-08-10", "2025-08-10");

        // Falha na consulta historica -> erro, cache nao tocado
        assertTrue(html.contains("Erro ao buscar logs"), html);
        assertEquals(1, sFalha.infosCache().size());
        assertEquals(s.infosCache().get(0).get("linhas"),
                sFalha.infosCache().get(0).get("linhas"));
    }

    private static String mesAbrev(int mes) {
        String[] abrev = {"", "Jan", "Feb", "Mar", "Apr", "May", "Jun",
                "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"};
        return abrev[mes];
    }

}
