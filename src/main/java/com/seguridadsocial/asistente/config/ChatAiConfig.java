package com.seguridadsocial.asistente.config;

import com.seguridadsocial.asistente.agente.NormativaHerramientas;
import com.seguridadsocial.asistente.rag.BuscadorHibrido;
import com.seguridadsocial.asistente.rag.EmbeddingsConPrefijo;
import com.seguridadsocial.asistente.rag.MetadataDocumentPostProcessor;
import com.seguridadsocial.asistente.rag.SeguimientoQueryTransformer;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.MessageChatMemoryAdvisor;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.memory.ChatMemoryRepository;
import org.springframework.ai.chat.memory.MessageWindowChatMemory;
import org.springframework.ai.chat.prompt.PromptTemplate;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.ollama.OllamaEmbeddingModel;
import org.springframework.ai.rag.advisor.RetrievalAugmentationAdvisor;
import org.springframework.ai.rag.generation.augmentation.ContextualQueryAugmenter;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.config.ConfigurableBeanFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Scope;
import org.springframework.core.io.Resource;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.util.StreamUtils;
import org.springframework.web.client.RestClient;
import reactor.core.scheduler.Schedulers;

import java.io.IOException;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

@Configuration
public class ChatAiConfig {

    /**
     * Cliente HTTP para Ollama (embeddings y chat sin streaming). En una aplicacion reactiva Spring
     * Boot no crea este bean ni aplica spring.http.client.*, y se acaba usando Reactor Netty con un
     * corte de 10 segundos, menos de lo que puede tardar Ollama en cargar un modelo. La ingesta no
     * es web y usa el de Spring Boot.
     */
    @Bean
    @Scope(ConfigurableBeanFactory.SCOPE_PROTOTYPE)
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.REACTIVE)
    RestClient.Builder restClientBuilder(
            @Value("${spring.http.client.connect-timeout:10s}") Duration conexion,
            @Value("${spring.http.client.read-timeout:5m}") Duration lectura) {
        JdkClientHttpRequestFactory fabrica = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(conexion).build());
        fabrica.setReadTimeout(lectura);
        return RestClient.builder().requestFactory(fabrica);
    }

    @Bean
    @Primary
    EmbeddingModel embeddingsConPrefijo(
            OllamaEmbeddingModel base, @Value("${spring.ai.ollama.embedding.model:embeddinggemma}") String modelo) {
        return new EmbeddingsConPrefijo(base, modelo);
    }

    @Bean
    @Primary
    ChatMemory chatMemory(ChatMemoryRepository chatMemoryRepository) {
        return MessageWindowChatMemory.builder()
                .chatMemoryRepository(chatMemoryRepository)
                .maxMessages(20)
                .build();
    }

    @Bean
    RetrievalAugmentationAdvisor retrievalAugmentationAdvisor(
            BuscadorHibrido buscador,
            @Value("classpath:prompts/rag-contexto.txt") Resource ragContexto,
            @Value("classpath:prompts/rag-sin-contexto.txt") Resource ragSinContexto) throws IOException {
        String conContexto = StreamUtils.copyToString(ragContexto.getInputStream(), StandardCharsets.UTF_8);
        String sinContexto = StreamUtils.copyToString(ragSinContexto.getInputStream(), StandardCharsets.UTF_8);
        return RetrievalAugmentationAdvisor.builder()
                .queryTransformers(new SeguimientoQueryTransformer())
                .documentRetriever(buscador)
                .documentPostProcessors(new MetadataDocumentPostProcessor())
                .queryAugmenter(ContextualQueryAugmenter.builder()
                        .allowEmptyContext(true)
                        .promptTemplate(new PromptTemplate(conContexto))
                        .emptyContextPromptTemplate(new PromptTemplate(sinContexto))
                        .build())
                .scheduler(Schedulers.immediate())
                .build();
    }

    @Bean
    MessageChatMemoryAdvisor messageChatMemoryAdvisor(ChatMemory chatMemory) {
        return MessageChatMemoryAdvisor.builder(chatMemory)
                .scheduler(Schedulers.immediate())
                .build();
    }

    @Bean
    @Qualifier("asistenteChatClient")
    ChatClient asistenteChatClient(
            ChatClient.Builder chatClientBuilder,
            MessageChatMemoryAdvisor messageChatMemoryAdvisor,
            RetrievalAugmentationAdvisor retrievalAugmentationAdvisor,
            NormativaHerramientas herramientas,
            @Value("${asistente.agente.herramientas:true}") boolean herramientasHabilitadas,
            @Value("classpath:prompts/sistema.txt") Resource sistema,
            @Value("classpath:prompts/herramientas.txt") Resource instruccionesHerramientas) throws IOException {
        String instrucciones = StreamUtils.copyToString(sistema.getInputStream(), StandardCharsets.UTF_8);
        ChatClient.Builder builder = chatClientBuilder
                .clone()
                .defaultAdvisors(messageChatMemoryAdvisor, retrievalAugmentationAdvisor);
        if (herramientasHabilitadas) {
            instrucciones += StreamUtils.copyToString(instruccionesHerramientas.getInputStream(), StandardCharsets.UTF_8);
            builder.defaultTools(herramientas);
        }
        return builder.defaultSystem(instrucciones).build();
    }
}
