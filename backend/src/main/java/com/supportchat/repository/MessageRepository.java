package com.supportchat.repository;

import java.util.List;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.supportchat.model.Message;

public interface MessageRepository extends JpaRepository<Message, Long> {

	// istoricul unei conversatii, cu expeditorul incarcat in acelasi SELECT
	@EntityGraph(attributePaths = "sender")
	List<Message> findByConversationIdOrderBySentAtAsc(Long conversationId);

	// mesajele necitite primite de un utilizator intr-o conversatie
	long countByConversationIdAndSenderIdNotAndReadFalse(Long conversationId, Long userId);

	// cel mai nou mesaj necitit primit de un utilizator (null daca nu are)
	@Query("select max(m.id) from Message m " +
			"where m.conversation.id = :conversationId and m.sender.id <> :userId and m.read = false")
	Long lastUnreadId(@Param("conversationId") Long conversationId, @Param("userId") Long userId);

	// marcheaza ca citite mesajele primite pana la upToId inclusiv (un singur UPDATE);
	// limita conteaza: un mesaj salvat intre timp ramane necitit, iar browserele afla exact pana unde
	@Modifying
	@Query("update Message m set m.read = true where m.conversation.id = :conversationId " +
			"and m.sender.id <> :userId and m.read = false and m.id <= :upToId")
	int markAsRead(@Param("conversationId") Long conversationId, @Param("userId") Long userId,
			@Param("upToId") Long upToId);
}
