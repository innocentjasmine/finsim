package io.github.mhnuk2007.finsim.registry.web;

import io.github.mhnuk2007.finsim.registry.Network;
import io.github.mhnuk2007.finsim.registry.NetworkCreationResult;
import io.github.mhnuk2007.finsim.registry.NetworkDirectory;
import io.github.mhnuk2007.finsim.registry.Registry;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Administration API for networks. Transfers on a network are added in a later issue. */
@RestController
@RequestMapping("/api/v1/networks")
class NetworkController {

  private final Registry registry;

  NetworkController(Registry registry) {
    this.registry = registry;
  }

  @PostMapping
  ResponseEntity<Network> create(@RequestBody CreateNetworkRequest request) {
    NetworkCreationResult result = registry.createNetwork(request.toCommand());
    return ResponseEntity.status(result.created() ? 201 : 200).body(result.network());
  }

  @GetMapping
  List<Network> list() {
    return registry.networks();
  }

  @GetMapping("/{networkId}")
  Network get(@PathVariable("networkId") String networkId) {
    return registry.network(networkId);
  }

  /**
   * Dynamic directory discovery endpoint for active network participants and declared capabilities.
   */
  @GetMapping("/{networkId}/directory")
  NetworkDirectory directory(@PathVariable("networkId") String networkId) {
    return registry.directory(networkId);
  }

  /** Adds an institution to the network. Idempotent. */
  @PostMapping("/{networkId}/members")
  Network addMember(
      @PathVariable("networkId") String networkId, @RequestBody AddMemberRequest request) {
    if (request == null
        || request.institutionId() == null
        || request.institutionId().trim().isEmpty()) {
      throw new io.github.mhnuk2007.finsim.registry.RegistryExceptions.InvalidInstitution(
          "institutionId must not be blank.");
    }
    return registry.addMember(networkId, request.institutionId().trim());
  }

  @DeleteMapping("/{networkId}/members/{institutionId}")
  ResponseEntity<Void> removeMember(
      @PathVariable("networkId") String networkId,
      @PathVariable("institutionId") String institutionId) {
    registry.removeMember(networkId, institutionId);
    return ResponseEntity.noContent().build();
  }
}
