package com.seguridadsocial.asistente.config;

import com.seguridadsocial.asistente.agente.NormativaHerramientas;
import com.seguridadsocial.asistente.rag.MetadataDocumentPostProcessor;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.MessageChatMemoryAdvisor;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.memory.ChatMemoryRepository;
import org.springframework.ai.chat.memory.MessageWindowChatMemory;
import org.springframework.ai.chat.prompt.PromptTemplate;
import org.springframework.ai.rag.advisor.RetrievalAugmentationAdvisor;
import org.springframework.ai.rag.generation.augmentation.ContextualQueryAugmenter;
import org.springframework.ai.rag.retrieval.search.DocumentRetriever;
import org.springframework.ai.rag.retrieval.search.VectorStoreDocumentRetriever;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.core.io.Resource;
import org.springframework.util.StreamUtils;
import reactor.core.scheduler.Schedulers;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

@Configuration
public class ChatAiConfig {

    @Bean
    @Primary
    ChatMemory chatMemory(ChatMemoryRepository chatMemoryRepository) {
        return MessageWindowChatMemory.builder()
                .chatMemoryRepository(chatMemoryRepository)
                .maxMessages(20)
                .build();
    }

    @Bean
    DocumentRetriever normativaDocumentRetriever(VectorStore vectorStore, RagProperties rag) {
        return VectorStoreDocumentRetriever.builder()
                .vectorStore(vectorStore)
                .topK(rag.topK())
                .similarityThreshold(rag.umbral())
                .build();
    }

    @Bean
    RetrievalAugmentationAdvisor retrievalAugmentationAdvisor(
            DocumentRetriever normativaDocumentRetriever,
            @Value("classpath:prompts/rag-contexto.txt") Resource ragContexto,
            @Value("classpath:prompts/rag-sin-contexto.txt") Resource ragSinContexto) throws IOException {
        String conContexto = StreamUtils.copyToString(ragContexto.getInputStream(), StandardCharsets.UTF_8);
        String sinContexto = StreamUtils.copyToString(ragSinContexto.getInputStream(), StandardCharsets.UTF_8);
        return RetrievalAugmentationAdvisor.builder()
                .documentRetriever(normativaDocumentRetriever)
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
