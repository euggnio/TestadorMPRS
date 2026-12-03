
package com.testeBanda.testador.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

@Service
public class NagiosSshService {

    @Value("${nagios.ssh.host}")
    private String host;

    @Value("${nagios.ssh.user}")
    private String user;

    @Value("${nagios.ssh.port:22}")
    private int port;

    @Value("${nagios.script.add-link:/usr/local/bin/add_host.sh}")
    private String script;

    public Resultado cadastrarLinkPrimario(
            String hostPai,
            String nomeLink,
            String ip) {

        nomeLink = "Ubitiqui";
        // Protege os argumentos para execução no shell remoto
        String comandoRemoto = "sudo -n " + escapar(script) + " "
                + escapar(hostPai) + " "
                + escapar(nomeLink) + " "
                + escapar(ip);

        ProcessBuilder pb = new ProcessBuilder(
                "ssh",
                "-p", String.valueOf(port),
                "-o", "BatchMode=yes",
                "-o", "StrictHostKeyChecking=no",
                user + "@" + host,
                comandoRemoto
        );

        pb.redirectErrorStream(true);

        Process process;

        try {
            process = pb.start();

            // Aguarda no máximo 60 segundos pela execução
            boolean terminou = process.waitFor(60, TimeUnit.SECONDS);

            if (!terminou) {
                process.destroyForcibly();
                return new Resultado(
                        false,
                        -1,
                        "Timeout aguardando resposta do Nagios."
                );
            }

            String saida;

            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(
                            process.getInputStream(),
                            StandardCharsets.UTF_8))) {

                saida = br.lines()
                        .collect(Collectors.joining("\n"));
            }

            int exitCode = process.exitValue();

            return new Resultado(
                    exitCode == 0,
                    exitCode,
                    saida
            );

        } catch (IOException e) {
            return new Resultado(false, -1,
                    "Erro ao iniciar SSH: " + e.getMessage());

        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();

            return new Resultado(false, -1,
                    "Execução SSH interrompida.");
        }
    }

    private String escapar(String valor) {
        return "'" + valor.replace("'", "'\\''") + "'";
    }

    public record Resultado(
            boolean sucesso,
            int exitCode,
            String mensagem
    ) {}
}
