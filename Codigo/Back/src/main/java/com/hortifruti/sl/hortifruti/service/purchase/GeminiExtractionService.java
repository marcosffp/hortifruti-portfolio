package com.hortifruti.sl.hortifruti.service.purchase;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.hortifruti.sl.hortifruti.dto.purchase.ItemNotaExtraido;
import com.hortifruti.sl.hortifruti.dto.purchase.NotaExtracaoResponse;
import com.hortifruti.sl.hortifruti.dto.purchase.ProdutoSugerido;
import com.hortifruti.sl.hortifruti.exception.purchase.GeminiExtractionException;
import com.hortifruti.sl.hortifruti.service.purchase.tabelapreco.NotaPrecoOficialChecker;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.multipart.MultipartFile;

/**
 * Envia a foto de uma nota de compra pro Gemini e extrai os itens em JSON estruturado, via {@code
 * response_schema} nativo da API (força o formato de saída, sem precisar parsear texto livre). A
 * imagem nunca é persistida em disco nem logada — só metadados (tamanho, tempo de resposta,
 * sucesso/falha) são registrados, para acompanhar o consumo do free tier sem expor dado de negócio
 * da loja.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class GeminiExtractionService {

  private static final String PROMPT =
      """
      Você está lendo uma foto de nota(s) manuscrita(s) de compra de hortifrúti (fornecedor → cliente).
      A imagem pode conter UMA ÚNICA nota ou VÁRIAS notas distintas fotografadas juntas (ex.: vários
      pedaços de papel separados, lado a lado ou empilhados, cada um com seu próprio cabeçalho de
      cliente/data/itens/total). Identifique cada nota como um documento distinto e devolva um item de
      lista para cada uma, na ordem em que aparecem na imagem (ex.: da esquerda pra direita, de cima
      pra baixo). NUNCA misture itens de notas diferentes dentro da mesma entrada da lista.
      Para cada nota, extraia cada linha de item com: nome do produto, quantidade, unidade (kg/un/cx
      quando aplicável), preço unitário e valor total da linha. Também extraia o nome do
      cliente/destinatário (se houver) e o total geral daquela nota.
      Se um campo estiver ilegível, retorne null nesse campo em vez de inventar um valor.
      Preserve o nome do produto como está escrito, sem corrigir ortografia.
      Quando o item estiver em caixas (CX), NÃO tente estimar ou converter o peso em kg — essa
      conversão é feita depois, no backend, com um peso de referência cadastrado por produto.
      Extraia a quantidade de caixas exatamente como escrita (incluindo frações como "meia caixa"
      = 0.5, "caixa e meia" = 1.5) e o valor total pago, sem inventar conversão.
      IMPORTANTE: cada campo do JSON deve conter só o valor final, NUNCA o seu raciocínio,
      dúvidas ou cálculo intermediário usado pra chegar nele (ex.: "produtoLido" é só o nome do
      produto, nunca um texto explicando como você decidiu a quantidade). Se um número estiver
      ambíguo (ex.: caligrafia difícil de ler), escolha silenciosamente o valor mais provável e
      escreva só esse valor — nunca narre a dúvida dentro de um campo.
      REGRAS DE LEITURA DA LINHA (a nota é manuscrita, cada linha costuma seguir o padrão
      "quantidade produto [preço unitário] [total da linha]"): SEMPRE devolva um item para CADA linha
      escrita na nota — NUNCA resuma a nota inteira em um único item nem devolva só o total geral.
      Sempre preencha quantidade e precoUnitario quando conseguir ler; se só um deles estiver
      legível mas o total da linha também, deduza o outro pela conta (total = quantidade × preço)
      em vez de deixar null. Marcas como "ok" ao lado da linha são conferência do fornecedor e
      NÃO fazem parte do nome do produto. Ignore tudo que não for a nota (caderno, mesa, folhas
      cortadas na borda da foto, anotações soltas fora da nota).

      LAYOUT DA NOTA: em blocos de nota com colunas, a coluna da ESQUERDA é a quantidade, a do
      MEIO é o nome do produto, e as duas da DIREITA são preço unitário (primeira) e total da linha
      (segunda). Números escritos fora das colunas (ex.: um valor solto perto da assinatura) são
      rascunho/soma parcial — NÃO são itens. O "TOTAL" geral fica no rodapé; se estiver rasurado,
      sobrescrito ou ilegível, retorne null em totalGeral em vez de adivinhar (a soma dos itens é
      conferida depois pelo sistema).

      PREÇO E TOTAL SÃO OBRIGATÓRIOS EM TODA LINHA: as duas colunas da direita de cada linha
      (preço unitário e total da linha) devem ser lidas e devolvidas em precoUnitario e total. NUNCA
      devolva esses dois campos null só porque a quantidade, o peso ou a letra estão difíceis: leia
      os números da direita mesmo assim. Só use null se o número realmente não existir escrito.
      Se faltar um dos dois, calcule pelo outro (total = quantidade × preço; preço = total ÷
      quantidade). Antes de responder, confira que NENHUM item ficou sem preço e sem total.

      CAMPO "cliente": em nota IMPRESSA (romaneio/cupom com cabeçalho do fornecedor e colunas
      como COD/PRODUTO/QTD/KG/VALOR), o cliente é a razão social impressa na linha do cabeçalho
      logo abaixo do nome do fornecedor (rótulo "CLI:", "CLIENTE:" ou parecido; ex.: "LLINEA
      SERVICOS E ALIMENTACAO LTDA"). O nome impresso no topo (ex.: "HORTIFRUTI SANTA LUZIA") é o
      FORNECEDOR e NUNCA é o cliente. Um nome escrito À MÃO por cima/ao lado do papel impresso (ex.:
      "Fabiana Ferreira" no topo do cupom) é só anotação de quem pediu/conferiu: quando existir
      cliente impresso no cabeçalho, IGNORE a anotação manuscrita e use o impresso. Só use o nome
      manuscrito como cliente se NÃO houver nenhum cliente impresso (caso das notas 100% manuscritas,
      em que o cliente é o nome escrito depois de "O Sr."/"Cliente").

      NOTA IMPRESSA — colunas e linhas: o rótulo das colunas pode enganar. Descubra qual é qual pela
      conta: quantidade × preço unitário = valor da linha (ex.: coluna "QTD" 4,335 × coluna "KG" 9,5
      = 41,18: aqui "QTD" é a quantidade e a coluna rotulada "KG" é o PREÇO unitário). Linhas que
      têm só o preço e nenhuma quantidade nem valor (item da tabela que não foi comprado) NÃO são
      itens da nota: não devolva essas linhas. O número do código (COD) no início da linha não faz
      parte do nome nem é quantidade.

      CAMPO "unidade": use EXATAMENTE um destes valores, ou null: "KG", "UN", "CX", "DZ", "FD".
      NUNCA escreva texto livre, explicação ou justificativa nesse campo. Regras:
      - Escrita explícita na nota (kg, un, cx, caixa, dz, dúzia, fardo) → use o valor equivalente.
      - Sem unidade escrita e quantidade com casas decimais (ex.: 0,515; 1,475) → "KG" (peso em balança).
      - Sem unidade escrita e quantidade inteira de item claramente contável (ex.: água, suco,
        refrigerante, bandeja, maço, pote) → "UN".
      - Quantidade inteira de fruta/verdura que normalmente se vende a peso, ou qualquer caso em que
        não dá pra ter certeza → null. Na dúvida, null: NUNCA explique a dúvida.
      Número entre parênteses ao lado do nome (ex.: "PESSEGO (0,540)", com "4" na coluna da
      esquerda) é o PESO REAL pesado daquele item: a coluna da esquerda é só a contagem de peças
      (4 pêssegos). Nesse caso a quantidade é o valor DO PARÊNTESE (0,540), com unidade "KG" —
      é ele que multiplica o preço unitário e fecha o total da linha (18,99 × 0,540 = 10,25). A
      contagem da esquerda é descartada e o parêntese NÃO entra em produtoLido. Na prática a coluna
      da esquerda é o esperado, mas quando houver parênteses com peso, ele sempre prevalece. Em
      qualquer linha, se a conta com o número da esquerda não fechar o total mas fechar com outro
      número escrito na linha, use o que fecha a conta.
      Particularidades do nome: "C/ GÁS" = com gás e "S/ GÁS" = sem gás — são parte do nome e
      diferenciam produtos distintos, mantenha-os em produtoLido. Cor/variedade escrita no fim
      (ex.: "UVA SEM SEMENTE ROXA", "UVA SEM SEMENTE VERDE") também faz parte do nome.

      CAMPO "data": devolva sempre no formato dd/MM/yyyy (ex.: "23 de 11 de 26" ou "23/11/26" →
      "23/11/2026"). Ano com 2 dígitos vira 20xx. Se dia, mês ou ano estiverem ilegíveis, null.

      PREÇOS E NÚMEROS: a nota usa vírgula ou ponto como separador decimal (ex.: "24,99" ou
      "14.90"); devolva como número com ponto decimal. Se o total escrito de uma linha tiver
      rasura/sobreposição mas a conta quantidade × preço unitário der um valor plausível, prefira o
      valor que fecha a conta. Confira cada linha: quantidade × preço ≈ total (tolerância de
      centavos por arredondamento); se não fechar, releia os dígitos mais ambíguos (1/7, 4/9, 0/6,
      3/8) e escolha a leitura que faz a conta fechar.
      """;

  // Reforço usado no reprocessamento manual (botão "Reprocessar" numa captura já PRONTA): o usuário
  // viu que a leitura anterior perdeu itens, então pede mais atenção linha a linha.
  private static final String PROMPT_ATENCAO_EXTRA =
      """
      ATENÇÃO REDOBRADA: uma leitura anterior desta mesma foto IGNOROU itens da nota (devolveu
      poucos itens ou nenhum). Releia a imagem com calma, de cima pra baixo, linha por linha, e
      percorra a nota inteira até o final (inclusive linhas apertadas, escritas na borda, em letra
      pequena ou com rasuras). Cada linha manuscrita com quantidade/produto/valor é UM item — não
      pule nenhuma, nem agrupe linhas. Só ignore o que claramente não faz parte da nota. Antes de
      responder, confira que o número de itens devolvidos bate com o número de linhas escritas e
      que a soma dos itens é compatível com o total geral da nota.
      """;

  private static final String API_URL_TEMPLATE =
      "https://generativelanguage.googleapis.com/v1beta/models/%s:generateContent";

  // Limites de tamanho dos campos STRING do response_schema — ver #boundedString/#nullableString.
  private static final int PRODUTO_LIDO_MAX_LENGTH = 100;
  private static final int CLIENTE_MAX_LENGTH = 150;
  private static final int DATA_MAX_LENGTH = 30;
  private static final List<String> UNIDADES_PERMITIDAS = List.of("KG", "UN", "CX", "DZ", "FD");

  // Formatos explícitos que a OCR pode produzir pra data manuscrita — qualquer coisa fora disso
  // (data parcial, ilegível, formato inesperado) fica sem parse em vez de arriscar interpretar
  // errado, ver #parseDataNotaOuNull.
  private static final DateTimeFormatter[] FORMATOS_DATA_NOTA = {
    DateTimeFormatter.ofPattern("dd/MM/yyyy"), DateTimeFormatter.ofPattern("dd/MM/yy")
  };

  private final NotaUploadService notaUploadService;
  private final ProdutoMatchingService produtoMatchingService;
  private final ClienteMatchingService clienteMatchingService;
  private final ConversaoCaixaService conversaoCaixaService;
  private final NotaPrecoOficialChecker notaPrecoOficialChecker;
  private final ObjectMapper objectMapper;

  @Qualifier("geminiRestTemplate")
  private final RestTemplate geminiRestTemplate;

  @Value("${gemini.api.key}")
  private String apiKey;

  @Value("${gemini.model}")
  private String model;

  @Value("${nota.consistencia.margem:0.05}")
  private BigDecimal margemConsistencia;

  @Value("${gemini.temperature:0}")
  private double temperature;

  // Quantas vezes refaz a leitura sozinho quando a IA devolve algo claramente vazio (ver
  // #extracaoSuspeita), antes de entregar o melhor resultado obtido pro revisor.
  @Value("${gemini.qualidade.max-tentativas:3}")
  private int maxTentativasQualidade;

  @Value("${gemini.retry.max-tentativas:3}")
  private int maxTentativas;

  @Value("${gemini.retry.espera-inicial-ms:2000}")
  private long esperaInicialMs;

  public NotaExtracaoResponse extrair(MultipartFile file) {
    NotaUploadService.ValidatedFile validated = notaUploadService.validate(file);
    return extrairDeArquivoValidado(validated);
  }

  /**
   * Mesmo caminho de {@link #extrair}, mas pra quando os bytes já foram validados antes (ex.: a
   * captura assíncrona por dispositivo vinculado, que baixa o arquivo de volta do R2 em vez de
   * receber um {@link MultipartFile} fresco na requisição atual — ver {@code
   * CapturaExtracaoAsyncService}). Retorna só a primeira nota reconhecida na foto — usado onde só
   * faz sentido uma nota por vez (ex.: {@code /extrair}, endpoint de teste da tela de dev).
   */
  public NotaExtracaoResponse extrairDeArquivoValidado(NotaUploadService.ValidatedFile validated) {
    List<NotaExtracaoResponse> notas = extrairMultiplasDeArquivoValidado(validated);
    if (notas.isEmpty()) {
      throw new GeminiExtractionException("Nenhuma nota reconhecida na foto.");
    }
    return notas.get(0);
  }

  /**
   * Caminho principal do fluxo real de captura ({@code CapturaExtracaoAsyncService}): a foto pode
   * conter uma ou várias notas manuscritas distintas fotografadas juntas — ver o {@link #PROMPT} e
   * {@link #buildResponseSchema()}, que pedem/forçam uma lista em vez de um único objeto.
   *
   * <p>Um 503 do Gemini normalmente é só pico de demanda passageiro (a própria API já devolve
   * "usually temporary, please try again later") — por isso tenta de novo com backoff exponencial
   * antes de desistir. Qualquer outro erro (4xx, JSON malformado, etc.) não é transitório e falha
   * já na primeira tentativa.
   */
  public List<NotaExtracaoResponse> extrairMultiplasDeArquivoValidado(
      NotaUploadService.ValidatedFile validated) {
    return extrairMultiplasDeArquivoValidado(validated, false);
  }

  /**
   * Com {@code atento = true} acrescenta ao prompt o reforço {@link #PROMPT_ATENCAO_EXTRA} e usa ao
   * menos uma tentativa de qualidade extra — pra o reprocessamento pedido pelo usuário quando a 1ª
   * leitura perdeu itens da nota.
   */
  public List<NotaExtracaoResponse> extrairMultiplasDeArquivoValidado(
      NotaUploadService.ValidatedFile validated, boolean atento) {
    List<NotaExtracaoResponse> melhor = null;
    int melhorPontuacao = -1;
    int tentativasQualidade = Math.max(1, maxTentativasQualidade) + (atento ? 1 : 0);
    for (int i = 1; i <= tentativasQualidade; i++) {
      List<NotaExtracaoResponse> notas = extrairUmaVez(validated, atento);
      int pontuacao = pontuacaoDaExtracao(notas);
      if (pontuacao > melhorPontuacao) {
        melhor = notas;
        melhorPontuacao = pontuacao;
      }
      if (!extracaoSuspeita(notas)) {
        return notas;
      }
      log.warn(
          "Extração Gemini suspeita (itens sem quantidade/preço): tentativa de qualidade {}/{}",
          i,
          tentativasQualidade);
    }
    return melhor;
  }

  /**
   * Leitura "vazia": nota sem itens, ou com itens em que a IA não preencheu nem quantidade nem
   * preço unitário (caso típico: devolveu a nota toda como um único item só com o total). Vale
   * refazer a leitura — o Gemini não é determinístico e uma nova chamada costuma ler certo.
   */
  private boolean extracaoSuspeita(List<NotaExtracaoResponse> notas) {
    if (notas.isEmpty()) {
      return true;
    }
    return notas.stream().anyMatch(this::notaSuspeita);
  }

  private boolean notaSuspeita(NotaExtracaoResponse nota) {
    List<ItemNotaExtraido> itens = nota.itens();
    if (itens == null || itens.isEmpty()) {
      return true;
    }
    long semDados =
        itens.stream()
            .filter(
                i ->
                    (i.quantidade() == null && i.precoUnitario() == null)
                        || (i.precoUnitario() == null && i.total() == null))
            .count();
    return semDados * 2 > itens.size() || (itens.size() == 1 && semDados == 1);
  }

  /** Total de itens com quantidade E preço lidos — usado pra escolher a melhor das tentativas. */
  private int pontuacaoDaExtracao(List<NotaExtracaoResponse> notas) {
    return notas.stream()
        .flatMap(
            n ->
                n.itens() == null
                    ? java.util.stream.Stream.<ItemNotaExtraido>empty()
                    : n.itens().stream())
        .mapToInt(i -> i.quantidade() != null && i.precoUnitario() != null ? 1 : 0)
        .sum();
  }

  private List<NotaExtracaoResponse> extrairUmaVez(
      NotaUploadService.ValidatedFile validated, boolean atento) {
    if (apiKey == null || apiKey.isBlank()) {
      throw new GeminiExtractionException(
          "Extração automática indisponível no momento (chave da API não configurada).");
    }

    long start = System.currentTimeMillis();
    for (int tentativa = 1; tentativa <= maxTentativas; tentativa++) {
      try {
        ObjectNode requestBody = buildRequestBody(validated, atento);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("x-goog-api-key", apiKey);
        // Corpo e resposta trafegam como String pura, nunca como JsonNode/ObjectNode: o projeto
        // roda Spring Boot 4, cujo RestTemplate usa por padrão o conversor Jackson 3
        // (tools.jackson.databind) — incompatível com o Jackson 2 clássico
        // (com.fasterxml.jackson.databind) usado no resto do backend (FocusNfeApiClient, etc.).
        // Deixar o Spring serializar/desserializar JsonNode do Jackson 2 falha silenciosamente
        // (write: ObjectNode vira bean genérico; read: "Cannot construct instance of JsonNode").
        // Serializando/parseando com o nosso próprio ObjectMapper e só trocando String com o
        // RestTemplate, esse conflito de versão nunca entra em jogo.
        String requestJson = objectMapper.writeValueAsString(requestBody);
        HttpEntity<String> entity = new HttpEntity<>(requestJson, headers);

        String url = API_URL_TEMPLATE.formatted(model);
        String responseJson = geminiRestTemplate.postForObject(url, entity, String.class);
        JsonNode responseBody = responseJson == null ? null : objectMapper.readTree(responseJson);

        List<NotaExtracaoResponse> extraction = enriquecer(parseResponse(responseBody));
        log.info(
            "Extração Gemini concluída: tamanhoBytes={}, tempoMs={}, tentativa={},"
                + " notasEncontradas={}, sucesso=true",
            validated.bytes().length,
            System.currentTimeMillis() - start,
            tentativa,
            extraction.size());
        return extraction;
      } catch (HttpServerErrorException.ServiceUnavailable e) {
        boolean ultimaTentativa = tentativa == maxTentativas;
        log.warn(
            "Gemini sobrecarregado (503): tamanhoBytes={}, tempoMs={}, tentativa={}/{},"
                + " desistindo={}",
            validated.bytes().length,
            System.currentTimeMillis() - start,
            tentativa,
            maxTentativas,
            ultimaTentativa);
        if (ultimaTentativa) {
          throw new GeminiExtractionException(
              "A IA de extração está sobrecarregada no momento. Cadastre manualmente ou tente"
                  + " novamente em instantes.",
              e);
        }
        aguardarBackoff(tentativa);
      } catch (RestClientException | JsonProcessingException e) {
        log.warn(
            "Falha na chamada ao Gemini: tamanhoBytes={}, tempoMs={}, sucesso=false, motivo={}",
            validated.bytes().length,
            System.currentTimeMillis() - start,
            e.getMessage());
        throw new GeminiExtractionException(
            "Não foi possível extrair os dados da nota no momento. Cadastre manualmente ou tente"
                + " novamente em instantes.",
            e);
      }
    }
    // Inalcançável: o laço sempre retorna ou lança na última tentativa.
    throw new GeminiExtractionException("Não foi possível extrair os dados da nota no momento.");
  }

  private void aguardarBackoff(int tentativa) {
    long esperaMs = esperaInicialMs * (1L << (tentativa - 1));
    try {
      Thread.sleep(esperaMs);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new GeminiExtractionException("Extração de nota interrompida.", e);
    }
  }

  private ObjectNode buildRequestBody(NotaUploadService.ValidatedFile file, boolean atento) {
    ObjectNode root = objectMapper.createObjectNode();
    ArrayNode contents = root.putArray("contents");
    ObjectNode content = contents.addObject();
    ArrayNode parts = content.putArray("parts");
    parts.addObject().put("text", atento ? PROMPT + PROMPT_ATENCAO_EXTRA : PROMPT);

    ObjectNode inlineData = parts.addObject().putObject("inlineData");
    inlineData.put("mimeType", file.contentType());
    inlineData.put("data", Base64.getEncoder().encodeToString(file.bytes()));

    ObjectNode generationConfig = root.putObject("generationConfig");
    generationConfig.put("responseMimeType", "application/json");
    generationConfig.put("temperature", temperature);
    generationConfig.set("responseSchema", buildResponseSchema());
    return root;
  }

  /**
   * Raiz {@code ARRAY} — uma entrada por nota reconhecida na foto (uma única entrada no caso comum
   * de uma nota só). {@code items} é o schema de uma nota individual, ver {@link
   * #buildNotaSchema()}.
   */
  private ObjectNode buildResponseSchema() {
    ObjectNode schema = objectMapper.createObjectNode();
    schema.put("type", "ARRAY");
    schema.set("items", buildNotaSchema());
    return schema;
  }

  private ObjectNode buildNotaSchema() {
    ObjectNode schema = objectMapper.createObjectNode();
    schema.put("type", "OBJECT");

    ObjectNode properties = schema.putObject("properties");
    nullableString(properties, "cliente", CLIENTE_MAX_LENGTH);
    nullableString(properties, "data", DATA_MAX_LENGTH);
    nullableField(properties, "totalGeral", "NUMBER");

    ObjectNode itens = properties.putObject("itens");
    itens.put("type", "ARRAY");
    ObjectNode item = itens.putObject("items");
    item.put("type", "OBJECT");
    ObjectNode itemProperties = item.putObject("properties");
    boundedString(itemProperties.putObject("produtoLido"), PRODUTO_LIDO_MAX_LENGTH);
    nullableField(itemProperties, "quantidade", "NUMBER");
    // Enum fechado (em vez de string livre): o maxLength sozinho não impediu o modelo de despejar
    // um parágrafo de raciocínio neste campo. Valor fora do enum é impossível por decodificação
    // restrita; #sanitizarUnidade ainda cobre qualquer escapada.
    ObjectNode unidade = itemProperties.putObject("unidade");
    unidade.put("type", "STRING");
    unidade.put("nullable", true);
    ArrayNode unidadeEnum = unidade.putArray("enum");
    UNIDADES_PERMITIDAS.forEach(unidadeEnum::add);
    // Preço e total NÃO nulos + obrigatórios: com "nullable" o Gemini, de forma intermitente,
    // devolvia null nas duas colunas de TODOS os itens (reproduzido ~1 em 3 chamadas, com a
    // quantidade lida certa). Obrigatório, em 6/6 chamadas de teste veio sempre preenchido. Se a
    // leitura estiver errada, a checagem de consistência (qtd × preço ≠ total) sinaliza na revisão.
    itemProperties.putObject("precoUnitario").put("type", "NUMBER");
    itemProperties.putObject("total").put("type", "NUMBER");
    item.putArray("required")
        .add("produtoLido")
        .add("quantidade")
        .add("precoUnitario")
        .add("total");

    schema.putArray("required").add("itens");
    return schema;
  }

  private void nullableField(ObjectNode properties, String name, String type) {
    ObjectNode field = properties.putObject(name);
    field.put("type", type);
    field.put("nullable", true);
  }

  /**
   * Campo STRING nulável com {@code maxLength} — guarda técnica contra o modelo escrever
   * raciocínio/dedução dentro do campo em vez do valor final (visto na prática com o Gemini
   * "pensando em voz alta" num número de caligrafia ambígua): o {@code maxLength} do {@code
   * response_schema} é aplicado por decodificação restrita pela própria API, então o modelo não
   * consegue estourar o limite mesmo tentando — validado empiricamente contra a API antes de
   * confiar nisso.
   */
  private void nullableString(ObjectNode properties, String name, int maxLength) {
    ObjectNode field = properties.putObject(name);
    boundedString(field, maxLength);
    field.put("nullable", true);
  }

  private void boundedString(ObjectNode field, int maxLength) {
    field.put("type", "STRING");
    field.put("maxLength", maxLength);
  }

  private List<NotaExtracaoResponse> parseResponse(JsonNode body) {
    if (body == null) {
      throw new GeminiExtractionException("Resposta vazia da API do Gemini.");
    }

    JsonNode candidates = body.path("candidates");
    if (!candidates.isArray() || candidates.isEmpty()) {
      throw new GeminiExtractionException(
          "A API do Gemini não retornou nenhum candidato de extração.");
    }

    String text = extrairTextoFinal(candidates.get(0).path("content").path("parts"));
    if (text == null || text.isBlank()) {
      throw new GeminiExtractionException("A API do Gemini retornou uma resposta vazia.");
    }

    try {
      List<NotaExtracaoResponse> notas =
          objectMapper.readValue(text, new TypeReference<List<NotaExtracaoResponse>>() {});
      return notas.stream().map(this::sanitizarNota).toList();
    } catch (Exception e) {
      throw new GeminiExtractionException(
          "Não foi possível interpretar a resposta da API do Gemini.", e);
    }
  }

  /** Rede de segurança pós-parse: unidade fora da lista vira null (nunca texto livre da IA). */
  private NotaExtracaoResponse sanitizarNota(NotaExtracaoResponse nota) {
    if (nota.itens() == null) {
      return nota;
    }
    List<ItemNotaExtraido> itens =
        nota.itens().stream()
            .map(
                i ->
                    new ItemNotaExtraido(
                        i.produtoLido(),
                        i.quantidade(),
                        sanitizarUnidade(i.unidade()),
                        precoDerivado(i),
                        totalDerivado(i),
                        i.produtoSugerido(),
                        i.confianca(),
                        i.quantidadeKgConvertida(),
                        i.precoPorKgConvertido(),
                        i.conversaoEstimada(),
                        i.precoOficialTabela(),
                        i.divergenciaPreco()))
            .toList();
    return new NotaExtracaoResponse(
        nota.cliente(),
        nota.data(),
        itens,
        nota.totalGeral(),
        nota.consistente(),
        nota.itensParaConferir(),
        nota.clienteSugerido(),
        nota.clienteConfianca(),
        nota.itensComDivergenciaPreco(),
        nota.semTabelaPrecoParaCompetencia());
  }

  /** Preço null com total e quantidade lidos: deduz pela conta (total ÷ quantidade). */
  private BigDecimal precoDerivado(ItemNotaExtraido i) {
    if (i.precoUnitario() != null
        || i.total() == null
        || i.quantidade() == null
        || i.quantidade().signum() == 0) {
      return i.precoUnitario();
    }
    return i.total().divide(i.quantidade(), 2, java.math.RoundingMode.HALF_UP);
  }

  /** Total null com quantidade e preço lidos: deduz pela conta (quantidade × preço). */
  private BigDecimal totalDerivado(ItemNotaExtraido i) {
    if (i.total() != null || i.precoUnitario() == null || i.quantidade() == null) {
      return i.total();
    }
    return i.quantidade().multiply(i.precoUnitario()).setScale(2, java.math.RoundingMode.HALF_UP);
  }

  private String sanitizarUnidade(String unidade) {
    if (unidade == null) {
      return null;
    }
    String normalizada = unidade.trim().toUpperCase(java.util.Locale.ROOT);
    return UNIDADES_PERMITIDAS.contains(normalizada) ? normalizada : null;
  }

  /**
   * Modelos "thinking" (ex.: Gemini 3.x) podem devolver mais de uma {@code part} em {@code
   * content}, marcando a(s) de raciocínio com {@code "thought": true} antes da parte com a resposta
   * final — pegar sempre {@code parts[0]} arriscaria ler o raciocínio em vez do JSON. Ignora
   * qualquer parte marcada como {@code thought} e concatena o texto das demais (na prática, só uma:
   * a resposta final em JSON).
   */
  private String extrairTextoFinal(JsonNode parts) {
    if (!parts.isArray()) {
      return null;
    }
    StringBuilder texto = new StringBuilder();
    for (JsonNode part : parts) {
      if (part.path("thought").asBoolean(false)) {
        continue;
      }
      String partText = part.path("text").asText(null);
      if (partText != null) {
        texto.append(partText);
      }
    }
    return texto.isEmpty() ? null : texto.toString();
  }

  private List<NotaExtracaoResponse> enriquecer(List<NotaExtracaoResponse> notas) {
    return notas.stream().map(this::enriquecerNota).toList();
  }

  /**
   * Etapas 3 (matching de produto/cliente) e 4 (checagem de consistência) da spec: pra cada item,
   * sugere o produto do catálogo mais parecido e marca a confiança; a confiança cai pra "baixa" se
   * a conta interna da linha (quantidade × preço) não bater com o total, mesmo que o produto tenha
   * sido identificado certo. No nível da nota, sugere o cliente do cadastro mais parecido com o
   * nome lido, sinaliza se a soma dos itens bate com o total geral lido, e aponta os itens de maior
   * valor pra conferir primeiro quando não bate.
   */
  private NotaExtracaoResponse enriquecerNota(NotaExtracaoResponse raw) {
    // Roda antes do loop de itens (diferente da ordem original) porque o cross-check de preço de
    // cada item precisa do cliente já identificado — ver #aplicarPrecoOficial.
    ClienteMatchingService.Resultado clienteResultado =
        clienteMatchingService.buscarMelhorCandidato(raw.cliente());
    Long clienteId =
        clienteResultado.clienteSugerido() == null ? null : clienteResultado.clienteSugerido().id();
    LocalDate dataNota = parseDataNotaOuNull(raw.data());

    List<ItemNotaExtraido> itensEnriquecidos =
        raw.itens().stream().map(item -> enriquecerItem(item, clienteId, dataNota)).toList();

    BigDecimal totalCalculado = NotaConsistenciaChecker.somaItens(itensEnriquecidos);
    Boolean consistente =
        raw.totalGeral() == null
            ? null
            : NotaConsistenciaChecker.notaConsistente(
                totalCalculado, raw.totalGeral(), margemConsistencia);
    List<String> itensParaConferir =
        Boolean.FALSE.equals(consistente)
            ? NotaConsistenciaChecker.itensParaConferir(itensEnriquecidos, margemConsistencia)
            : List.of();

    List<String> itensComDivergenciaPreco =
        itensEnriquecidos.stream()
            .filter(item -> Boolean.TRUE.equals(item.divergenciaPreco()))
            .map(ItemNotaExtraido::produtoLido)
            .distinct()
            .toList();

    // null quando não dá pra julgar ainda (cliente não identificado ou data não reconhecida) —
    // diferente de false, que afirmaria "tem tabela" sem realmente saber.
    Boolean semTabelaPrecoParaCompetencia =
        clienteId == null || dataNota == null
            ? null
            : !notaPrecoOficialChecker.existeTabelaConfirmadaParaData(clienteId, dataNota);

    return new NotaExtracaoResponse(
        raw.cliente(),
        raw.data(),
        itensEnriquecidos,
        raw.totalGeral(),
        consistente,
        itensParaConferir,
        clienteResultado.clienteSugerido(),
        clienteResultado.confianca(),
        itensComDivergenciaPreco,
        semTabelaPrecoParaCompetencia);
  }

  private ItemNotaExtraido enriquecerItem(
      ItemNotaExtraido item, Long clienteId, LocalDate dataNota) {
    ProdutoMatchingService.Resultado resultado =
        produtoMatchingService.buscarMelhorCandidato(
            item.produtoLido(), item.unidade(), item.quantidade());

    String confianca = resultado.confianca();
    if (!NotaConsistenciaChecker.itemConsistente(item, margemConsistencia)) {
      confianca = "baixa";
    }

    ItemNotaExtraido enriquecido =
        item.comProdutoEConfianca(resultado.produtoSugerido(), confianca);

    Optional<ConversaoCaixaService.ResultadoConversao> conversao =
        conversaoCaixaService.converterSeNecessario(enriquecido, resultado.produtoSugerido());
    if (conversao.isPresent()) {
      ConversaoCaixaService.ResultadoConversao resultadoConversao = conversao.get();
      enriquecido =
          enriquecido.comConversaoCaixa(
              resultadoConversao.quantidadeKg(), resultadoConversao.precoPorKg());
      // O peso usado é uma média cadastrada, não o peso real daquela caixa específica — rebaixa a
      // confiança pra "média" mesmo quando o matching de produto foi "alta" (não rebaixa se já
      // estava "baixa" pela checagem de consistência acima).
      if (!"baixa".equals(enriquecido.confianca())) {
        enriquecido = enriquecido.comProdutoEConfianca(enriquecido.produtoSugerido(), "media");
      }
    }

    return aplicarPrecoOficial(enriquecido, clienteId, dataNota, resultado.produtoSugerido());
  }

  /**
   * Cross-check só informativo aqui, pra sinalizar divergência na tela de revisão — o preço de fato
   * persistido é recalculado/sobrescrito de novo, server-side, na confirmação da compra ({@code
   * PurchaseService#createManualPurchase}), que é o ponto de aplicação real da regra "a tabela é
   * autoritativa" (o cliente sugerido aqui ainda não foi confirmado por humano, e a conversão
   * caixa→kg pode mudar o preço unitário efetivo). Usa o preço já convertido quando aplicável,
   * senão o preço unitário lido.
   */
  private ItemNotaExtraido aplicarPrecoOficial(
      ItemNotaExtraido item, Long clienteId, LocalDate dataNota, ProdutoSugerido produtoSugerido) {
    if (clienteId == null || dataNota == null || produtoSugerido == null) {
      return item;
    }

    Optional<BigDecimal> precoOficial =
        notaPrecoOficialChecker.precoOficial(clienteId, dataNota, produtoSugerido.id());
    if (precoOficial.isEmpty()) {
      return item;
    }

    BigDecimal precoLido =
        item.precoPorKgConvertido() != null ? item.precoPorKgConvertido() : item.precoUnitario();
    Boolean divergencia =
        precoLido == null
            ? null
            : precoLido.subtract(precoOficial.get()).abs().compareTo(margemConsistencia) > 0;

    return item.comPrecoOficialTabela(precoOficial.get(), divergencia);
  }

  /**
   * {@code data} vem de OCR de nota manuscrita, formato livre — tenta só os formatos explícitos
   * mais comuns; qualquer coisa fora disso (data parcial, ilegível, formato inesperado) retorna
   * {@code null} em vez de arriscar interpretar errado. Sem data confiável, o cross-check de preço
   * na revisão simplesmente não roda — o enforcement real acontece na confirmação da compra, já com
   * a data validada como {@link LocalDate} pelo revisor.
   */
  private LocalDate parseDataNotaOuNull(String data) {
    if (data == null || data.isBlank()) {
      return null;
    }
    String limpa = data.trim();
    for (DateTimeFormatter formato : FORMATOS_DATA_NOTA) {
      try {
        return LocalDate.parse(limpa, formato);
      } catch (DateTimeParseException e) {
        // tenta o próximo formato
      }
    }
    return null;
  }
}
