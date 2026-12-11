package com.openframe.delivery.dispatch;

import com.openframe.kafka.model.KafkaMessage;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

// several hand-offs in one record, each read as if it came alone.
// WARNING: a client-service older than this class cannot read the record and skips it: the commands in it are lost
// while such a pod still consumes the topic.
@Data
@NoArgsConstructor
@AllArgsConstructor
public class DeliveryDispatchBatchMessage implements KafkaMessage {

    private List<DeliveryDispatchMessage> messages;
}
