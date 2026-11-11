package com.testeBanda.testador.controlers;

import com.testeBanda.testador.models.Queda;
import com.testeBanda.testador.service.QuedaService;
import com.testeBanda.testador.service.TesterService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import reactor.core.publisher.Flux;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;

@Controller
public class FluxController {

    private final TesterService testerService;
    private final QuedaService quedaService;

    @Autowired
    public FluxController(TesterService testerService, QuedaService quedaService) {
        this.testerService = testerService;
        this.quedaService = quedaService;
    }

    private record TestStatus(String nome, String velocidade, Boolean statusTeste) {}

    @GetMapping(path = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<TestStatus> streamFlux() {
        return Flux.interval(Duration.ofSeconds(1))
                .onBackpressureDrop()
                .map(sequence -> new TestStatus(testerService.getCidadeEmTeste(), "0",testerService.isIniciado()));
    }

    @GetMapping(path = "/novas_quedas", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<List<Queda>> streamQuedas() {
        return Flux.interval(Duration.ofSeconds(15))
                .onBackpressureDrop()
                .map(sequence -> quedaService.findQuedasDoDiaAtual(LocalDate.now()));
    }

}
