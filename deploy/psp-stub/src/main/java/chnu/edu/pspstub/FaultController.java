package chnu.edu.pspstub;

import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
class FaultController {

    private final Faults faults;

    FaultController(Faults faults) {
        this.faults = faults;
    }

    @GetMapping("/admin/faults")
    PspProperties.FaultSettings current() {
        return faults.current();
    }

    @PutMapping("/admin/faults")
    PspProperties.FaultSettings update(@Valid @RequestBody PspProperties.FaultSettings settings) {
        faults.set(settings);
        return settings;
    }
}
