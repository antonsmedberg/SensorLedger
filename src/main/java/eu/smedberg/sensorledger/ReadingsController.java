package eu.smedberg.sensorledger;

import java.io.IOException;
import java.io.InputStream;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1/readings")
class ReadingsController {
    private final ReadingStore store;

    ReadingsController(ReadingStore store) {
        this.store = store;
    }

    @PutMapping(path = "/{asset}/{sequence}", consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    ResponseEntity<Void> put(@PathVariable long asset, @PathVariable long sequence,
                             InputStream body) throws IOException {
        if (!Reading.validKey(asset, sequence)) {
            return ResponseEntity.badRequest().build();
        }
        // One extra byte detects oversized frames even without Content-Length.
        byte[] frame = body.readNBytes(Reading.SIZE + 1);
        if (frame.length > Reading.SIZE) {
            return ResponseEntity.status(HttpStatus.CONTENT_TOO_LARGE).build();
        }
        Reading reading;
        try {
            reading = Reading.decode(frame);
        } catch (Reading.InvalidFrame invalid) {
            return ResponseEntity.badRequest().build();
        }
        if (asset != reading.assetId() || sequence != reading.sequence()) {
            return ResponseEntity.unprocessableContent().build();
        }

        return switch (store.append(reading)) {
            case CREATED -> ResponseEntity.status(HttpStatus.CREATED).build();
            case REPLAY -> ResponseEntity.noContent().build();
            case CONFLICT -> ResponseEntity.status(HttpStatus.CONFLICT).build();
        };
    }

    @GetMapping("/{asset}/{sequence}")
    ResponseEntity<Reading> get(@PathVariable long asset, @PathVariable long sequence) {
        if (!Reading.validKey(asset, sequence)) {
            return ResponseEntity.badRequest().build();
        }
        return ResponseEntity.of(store.find(asset, sequence));
    }

    @GetMapping("/{asset}/latest")
    ResponseEntity<Reading> latest(@PathVariable long asset) {
        if (!Reading.validAsset(asset)) {
            return ResponseEntity.badRequest().build();
        }
        return ResponseEntity.of(store.latest(asset));
    }
}
