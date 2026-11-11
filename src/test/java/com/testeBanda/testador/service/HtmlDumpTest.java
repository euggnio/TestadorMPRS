package com.testeBanda.testador.service;

import com.testeBanda.testador.models.Cidades;
import com.testeBanda.testador.repository.CidadesRepository;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.List;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class HtmlDumpTest {

    @Test
    void dump() throws Exception {
        CidadesRepository repo = mock(CidadesRepository.class);
        when(repo.findAll()).thenReturn(List.of(new Cidades()));
        SyslogSshService s = new SyslogSshService(repo);
        Files.writeString(Paths.get("target", "logzeitor-dump.html"), s.buscarLogsHtml());
    }
}
