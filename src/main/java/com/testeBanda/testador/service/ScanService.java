package com.testeBanda.testador.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.testeBanda.testador.api.GlpiAPI;
import com.testeBanda.testador.models.Cidades;
import com.testeBanda.testador.models.Dispositivos;
import com.testeBanda.testador.repository.CidadesRepository;
import lombok.extern.slf4j.Slf4j;
import org.snmp4j.CommunityTarget;
import org.snmp4j.PDU;
import org.snmp4j.Snmp;
import org.snmp4j.TransportMapping;
import org.snmp4j.event.ResponseEvent;
import org.snmp4j.mp.SnmpConstants;
import org.snmp4j.smi.*;
import org.snmp4j.transport.DefaultUdpTransportMapping;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import java.io.IOException;
import java.net.InetAddress;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.*;

@Service
@Slf4j
public class ScanService {

    @Autowired
    CidadesRepository cidadesRepository;
    @Autowired
    DispositivosService dispositivosService;
    @Autowired
    GlpiAPI glpiAPI;

    @Value("${varredura.desligar}")
    private boolean desligar;


    /**
     * Calcula o range de IPs (network, broadcast) de uma sub-rede dado um IP e CIDR.
     */
    private static String[] calcularRangeRede(String ip, int cidr) {
        String[] partes = ip.split("\\.");
        int ipNum = ((Integer.parseInt(partes[0]) & 0xFF) << 24)
                  | ((Integer.parseInt(partes[1]) & 0xFF) << 16)
                  | ((Integer.parseInt(partes[2]) & 0xFF) << 8)
                  |  (Integer.parseInt(partes[3]) & 0xFF);
        int mascara = cidr == 0 ? 0 : (0xFFFFFFFF << (32 - cidr));
        int network   = ipNum & mascara;
        int broadcast = network | ~mascara;
        String n = ((network >> 24) & 0xFF) + "." + ((network >> 16) & 0xFF) + "."
                 + ((network >> 8)  & 0xFF) + "." + ((network)       & 0xFF);
        String b = ((broadcast >> 24) & 0xFF) + "." + ((broadcast >> 16) & 0xFF) + "."
                 + ((broadcast >> 8)  & 0xFF) + "." + ((broadcast)       & 0xFF);
        return new String[]{ n, b };
    }

    /**
     * Retorna todas as redes de uma cidade: rede principal + VLANs.
     * Cada entrada é String[]{ networkAddress, broadcastAddress }.
     */
    private static List<String[]> listarRedes(Cidades c) {
        List<String[]> redes = new ArrayList<>();
        int notacao = Integer.parseInt(c.getNotacao());
        redes.add(calcularRangeRede(c.getIp(), notacao));
        String vlans = c.getVlans();
        if (vlans != null && !vlans.isBlank()) {
            for (String vlan : vlans.split(",")) {
                String trimmed = vlan.trim();
                if (trimmed.isEmpty()) continue;
                String[] partes = trimmed.split("/");
                if (partes.length != 2) {
                    log.warn("VLAN formato inválido '{}', ignorando", trimmed);
                    continue;
                }
                String ipVlan = partes[0].trim();
                String cidrStr = partes[1].trim();
                try {
                    int cidrVlan = Integer.parseInt(cidrStr);
                    if (cidrVlan < 1 || cidrVlan > 30) {
                        log.warn("VLAN CIDR inválido {}/{}", ipVlan, cidrVlan);
                        continue;
                    }
                    redes.add(calcularRangeRede(ipVlan, cidrVlan));
                } catch (NumberFormatException e) {
                    log.warn("VLAN CIDR não numérico '{}', ignorando", cidrStr);
                }
            }
        }
        return redes;
    }

    //Responsável por pegar os IPS sem cidades cadastrados
    public List<String> ipsSemCidade(List<Cidades> cidades) {
        Set<String> todosIpsCidades = new HashSet<>();
        for (Cidades c : cidades) {
            for (String[] rede : listarRedes(c)) {
                String[] netParts  = rede[0].split("\\.");
                String[] bcastParts = rede[1].split("\\.");
                int netNum  = ((Integer.parseInt(netParts[0])  & 0xFF) << 24) | ((Integer.parseInt(netParts[1])  & 0xFF) << 16) | ((Integer.parseInt(netParts[2])  & 0xFF) << 8) | (Integer.parseInt(netParts[3])  & 0xFF);
                int bcastNum = ((Integer.parseInt(bcastParts[0]) & 0xFF) << 24) | ((Integer.parseInt(bcastParts[1]) & 0xFF) << 16) | ((Integer.parseInt(bcastParts[2]) & 0xFF) << 8) | (Integer.parseInt(bcastParts[3]) & 0xFF);
                for (int i = netNum + 1; i < bcastNum; i++) {
                    todosIpsCidades.add(((i >> 24) & 0xFF) + "." + ((i >> 16) & 0xFF) + "."
                            + ((i >> 8)  & 0xFF) + "." + ((i)       & 0xFF));
                }
            }
        }
        List<String> ipsLimpos = new ArrayList<>();
        for (int i = 1; i < 255; i++) {
            String ip = "172.17." + i + ".1";
            if (!todosIpsCidades.contains(ip)) {
                ipsLimpos.add(ip);
            }
        }
        return ipsLimpos;
    }

    public void varrerCidades() {
        if ( desligar ) return;

        List<Cidades> cidades = cidadesRepository.findAll();

        if ( cidades.isEmpty() ) return;
        List<String> ipsLimpos = ipsSemCidade(cidades);
        LocalDate hoje = LocalDate.now();
        Semaphore semaforoScans = new Semaphore(80);
        ExecutorService routerExecutor = Executors.newFixedThreadPool(3);
        ExecutorService vThreadExecutor = Executors.newVirtualThreadPerTaskExecutor();
        Semaphore semaforoPjs = new Semaphore(3);

        try (TransportMapping transport = new DefaultUdpTransportMapping();
             Snmp snmp = new Snmp(transport)) {

            transport.listen();
            glpiAPI.getSessionToken();
            for (String ip : ipsLimpos) {

                routerExecutor.submit(() -> {
                    try {
                        semaforoPjs.acquire();
                        log.info(">>>> Iniciando varredura em: {}", ip);
                        List<Dispositivos> encontrados = scanearHost(snmp, ip, vThreadExecutor, semaforoScans);
                        dispositivosService.salvarResultadosOrfaos(encontrados, hoje);
                        log.info("Varredura salva para cidade: {}", ip);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        log.error("Thread interrompida para {}", ip);
                    } catch (Exception e) {
                        log.error("Erro na varredura de {}: {}", ip, e.getMessage());
                    } finally {
                        semaforoPjs.release();
                    }
                });
            }

            for (Cidades cidade : cidades) {
                if ( cidade.getUltimaVarredura() != null && hoje.equals(cidade.getUltimaVarredura().toLocalDate()) ) {
                    log.info("Varredura já efetuada em {}", cidade.getNome());
                    continue;
                }
                routerExecutor.submit(() -> {
                    try {
                        semaforoPjs.acquire();
                        String threadName = Thread.currentThread().getName();
                        log.info("[{}] >>>> Iniciando varredura em: {}", threadName, cidade.getNome());
                        List<Dispositivos> encontrados = scanearHost(snmp, cidade, vThreadExecutor, semaforoScans);
                        log.info("[{}] Dispositivos de {} encontrados: {}", threadName, cidade.getNome(), encontrados.size());
                        dispositivosService.salvarResultadosCidade(cidade, encontrados, hoje);
                        log.info("[{}] Varredura salva para cidade: {}", threadName, cidade.getNome());
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        log.error("Thread interrompida para {}", cidade.getNome());
                    } catch (Exception e) {
                        log.error("Erro na varredura de {}: {}", cidade.getNome(), e.getMessage());
                    } finally {
                        semaforoPjs.release();
                    }
                });
            }

            routerExecutor.shutdown();
            if ( !routerExecutor.awaitTermination(2, TimeUnit.HOURS) ) {
                log.warn("routerExecutor não terminou");
                routerExecutor.shutdownNow();
            }
            vThreadExecutor.shutdown();
            if ( !vThreadExecutor.awaitTermination(10, TimeUnit.MINUTES) ) {
                log.warn("vThreadExecutor não terminou");
                vThreadExecutor.shutdownNow();
            }
        } catch (IOException e) {
            log.error("Erro na camada de rede: {}", e.getMessage());
            throw new RuntimeException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.error("Varredura interrompida: {}", e.getMessage());
            routerExecutor.shutdownNow();
            vThreadExecutor.shutdownNow();
        }
    }

    private List<Dispositivos> scanearHost(Snmp snmp, String ip, ExecutorService executor, Semaphore semaphore) {
        String[] partesIp = ip.split("\\.");
        String baseIp = partesIp[0] + "." + partesIp[1] + "." + partesIp[2] + ".";
        List<Future<?>> futures = new ArrayList<>();
        List<Dispositivos> dispositivos = Collections.synchronizedList(new ArrayList<>());

        Map<String, String> arpCache = carregarArpDoMikrotik(snmp, ip, "public");
        for (int i = 0; i < 254; i++) {
                final String ipFinal = baseIp + i;
                Future<?> future = executor.submit(() -> {
                    try {
                        semaphore.acquire();
                        try {
                            Dispositivos d = processarHost(snmp, ipFinal, arpCache);
                            if ( d != null ) {
                                dispositivos.add(d);
                            }
                        } finally {
                            semaphore.release();
                        }
                    } catch (Exception e) {
                        dispositivos.add(new Dispositivos(ipFinal, "ERRO", e.getMessage(), null));
                    }
                    return null;
                });
                futures.add(future);
        }
        for (Future<?> future : futures) {
            try {
                future.get(5, TimeUnit.MINUTES);
            } catch (TimeoutException e) {
                future.cancel(true);
            } catch (Exception e) {
                System.err.println("Erro na task: " + e.getMessage());
            }
        }
        return dispositivos;
    }


    private List<Dispositivos> scanearHost(Snmp snmp, Cidades cidade, ExecutorService executor, Semaphore semaphore) {
        List<String[]> redes = listarRedes(cidade);
        List<Future<?>> futures = new ArrayList<>();
        List<Dispositivos> dispositivos = Collections.synchronizedList(new ArrayList<>());

        String[] partesIp = cidade.getIp().split("\\.");
        String routerIp = partesIp[0] + "." + partesIp[1] + "." + partesIp[2] + ".1";
        Map<String, String> arpCache = carregarArpDoMikrotik(snmp, routerIp, "public");

        for (String[] rede : redes) {
            String[] netParts = rede[0].split("\\.");
            String[] bcastParts = rede[1].split("\\.");
            int netNum  = ((Integer.parseInt(netParts[0])  & 0xFF) << 24) | ((Integer.parseInt(netParts[1])  & 0xFF) << 16) | ((Integer.parseInt(netParts[2])  & 0xFF) << 8) | (Integer.parseInt(netParts[3])  & 0xFF);
            int bcastNum = ((Integer.parseInt(bcastParts[0]) & 0xFF) << 24) | ((Integer.parseInt(bcastParts[1]) & 0xFF) << 16) | ((Integer.parseInt(bcastParts[2]) & 0xFF) << 8) | (Integer.parseInt(bcastParts[3]) & 0xFF);

            for (int ipNum = netNum + 1; ipNum < bcastNum; ipNum++) {
                final String ip = ((ipNum >> 24) & 0xFF) + "." + ((ipNum >> 16) & 0xFF) + "."
                        + ((ipNum >> 8)  & 0xFF) + "." + ((ipNum)       & 0xFF);

                Future<?> future = executor.submit(() -> {
                    try {
                        semaphore.acquire();
                        try {
                            Dispositivos d = processarHost(snmp, ip, arpCache);
                            if ( d != null ) {
                                dispositivos.add(d);
                            }
                        } finally {
                            semaphore.release();
                        }
                    } catch (Exception e) {
                        dispositivos.add(new Dispositivos(ip, "N/A", "N/A", null));
                    }
                    return null;
                });
                futures.add(future);
            }
        }
        for (Future<?> future : futures) {
            try {
                future.get(5, TimeUnit.MINUTES);
            } catch (TimeoutException e) {
                future.cancel(true);
            } catch (Exception e) {
                System.err.println("Erro na task: " + e.getMessage());
            }
        }
        return dispositivos;
    }


    private Dispositivos processarHost(Snmp snmp, String ip, Map<String, String> arp) throws IOException {
        InetAddress inet = InetAddress.getByName(ip);
        String hostname = "";
        String descricao = "N/A";
        String nomeUsuario = "N/A";

        //ta pingavel?
        if ( inet.isReachable(500) ) {
            String name = inet.getHostName();
            //não resolvido com tombo vai snmp
            if ( name.equals(ip) ) {
                String[] dados = scanHost(snmp, ip, 161, "public");
                //snmp deu erro vai de arp
                if ( dados.length < 2 ) {
                    hostname = arp.getOrDefault(ip, "N/A");
                    if ( hostname.contains("48:7A") ) {
                        hostname = "ALCATEL VOIP";
                    }
                    else if ( hostname.contains("D8:B3:70")
                            || hostname.contains("04:18:D6")
                            || hostname.contains("24:5A:4C")
                            || hostname.contains("58:D6:1F")
                            || hostname.contains("F4:E2:C6")
                            || hostname.contains("74:FA:29")
                            || hostname.contains("AC:8B:A9")
                            || hostname.contains("78:45:58")
                            || hostname.contains("70:A7:41")
                    ) {
                        hostname = "Ubiquiti AP Wifi";
                    }
                } else {
                    hostname = dados[0];
                    descricao = dados[1];
                }
            }
            //Its a PC deve ter t111111.mp.rs.gov.br
            else {
                String nomeHost = name.contains(".")
                        ? name.substring(0, name.indexOf("."))
                        : name;
                hostname = nomeHost;
                boolean ehPc = nomeHost.matches("(?i)^t\\d{6}$");
                if (ehPc) {
                    JsonNode node = glpiAPI.getComputerData(nomeHost);
                    if (node != null) {
                        nomeUsuario = node.has("70") &&
                                !Objects.equals(node.get("70").asText(), "null")
                                ? node.get("70").asText()
                                : "N/A";
                        descricao = node.has("45")
                                ? node.get("45").asText()
                                : "N/A";
                    }
                } else {
                    descricao = "Servidor/Dispositivo";
                    nomeUsuario = "N/A";
                }
            }
        } else {
            log.debug("DISPOSITIVO DO IP {} ESTÁ OFF", ip);
            return null;
        }
        System.out.println( ip + " " +hostname + " " + descricao + " " + nomeUsuario);
        return new Dispositivos(ip, hostname, descricao, nomeUsuario);
    }

    public Map<String, String> carregarArpDoMikrotik(Snmp snmp, String mikrotikIp, String community) {
        Map<String, String> arpCache = new HashMap<>();
        try {
            Address targetAddress = new UdpAddress(mikrotikIp + "/161");
            CommunityTarget target = new CommunityTarget();
            target.setCommunity(new OctetString(community));
            target.setAddress(targetAddress);
            target.setRetries(1);
            target.setTimeout(3000);
            target.setVersion(SnmpConstants.version2c);

            OID baseOid = new OID("1.3.6.1.2.1.4.22.1.2");
            PDU pdu = new PDU();
            pdu.add(new VariableBinding(baseOid));
            pdu.setType(PDU.GETNEXT);

            while (true) {
                ResponseEvent event = snmp.send(pdu, target);
                if ( event == null || event.getResponse() == null ) break;

                VariableBinding vb = event.getResponse().get(0);
                if ( vb == null || !vb.getOid().startsWith(baseOid) ) break;

                String[] parts = vb.getOid().toString().split("\\.");
                String ip = parts[parts.length - 4] + "." +
                        parts[parts.length - 3] + "." +
                        parts[parts.length - 2] + "." +
                        parts[parts.length - 1];

                OctetString macOctet = (OctetString) vb.getVariable();
                byte[] bytes = macOctet.getValue();
                if ( bytes.length == 6 ) {
                    StringBuilder mac = new StringBuilder();
                    for (int i = 0; i < bytes.length; i++) {
                        if ( i > 0 ) mac.append(":");
                        mac.append(String.format("%02X", bytes[i] & 0xFF));
                    }
                    arpCache.put(ip, mac.toString());
                }

                pdu = new PDU();
                pdu.add(new VariableBinding(vb.getOid()));
                pdu.setType(PDU.GETNEXT);
            }

            System.out.println("ARP cache carregado: " + arpCache.size() + " entradas");

        } catch (Exception e) {
            System.out.println("Erro ARP SNMP Mikrotik: " + e.getMessage());
        }
        return arpCache;
    }

    private String[] scanHost(Snmp snmp, String ip, int port, String community) {
        try {
            Address targetAddress = new UdpAddress(ip + "/" + port);

            CommunityTarget target = new CommunityTarget();
            target.setCommunity(new OctetString(community));
            target.setAddress(targetAddress);
            target.setRetries(1);
            target.setTimeout(3000);
            target.setVersion(SnmpConstants.version2c);

            PDU pdu = new PDU();
            pdu.add(new VariableBinding(new OID("1.3.6.1.2.1.1.1.0")));
            pdu.add(new VariableBinding(new OID("1.3.6.1.2.1.1.5.0")));
            pdu.setType(PDU.GET);

            ResponseEvent response = snmp.send(pdu, target);

            if ( response == null || response.getResponse() == null ) return new String[0];
            ;

            VariableBinding vb = response.getResponse().get(0);
            VariableBinding vbx = response.getResponse().get(1);

            if ( vb == null || vb.getVariable() == null ) {
                return new String[0];
            }
            return new String[]{
                    vbx.getVariable().toString(),
                    vb.getVariable().toString()
            };

        } catch (Exception e) {
            return new String[0];
        }
    }
}