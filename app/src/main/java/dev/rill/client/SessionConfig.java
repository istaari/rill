package dev.rill.client;

import org.libtorrent4j.SettingsPack;
import org.libtorrent4j.swig.alert;
import org.libtorrent4j.swig.dht_bootstrap_alert;
import org.libtorrent4j.swig.libtorrent;
import org.libtorrent4j.swig.settings_pack;

/** Pure-Java libtorrent session configuration tuned for mobile throughput and safety. */
final class SessionConfig {
  private static final int CONNECTIONS_LIMIT = 240;
  private static final int MAX_PEERLIST_SIZE = 2000;
  private static final int STOP_TRACKER_TIMEOUT_SEC = 1;
  private static final int CONNECT_BOOST = 60;
  private static final int CONNECTION_SPEED = 60;
  private static final int UTP_CONNECT_TIMEOUT_MS = 1500;
  private static final int DHT_SEARCH_BRANCHING = 8;
  private static final int MAX_HTTP_ANNOUNCES = 12;
  private static final int RECV_SOCKET_BUFFER_BYTES = 2 * 1024 * 1024;
  private static final int SEND_SOCKET_BUFFER_BYTES = 512 * 1024;
  private static final int SEND_BUFFER_WATERMARK = 1024 * 1024;
  private static final int SEND_BUFFER_LOW_WATERMARK = 256 * 1024;
  private static final int SEND_BUFFER_WATERMARK_FACTOR = 150;
  private static final int MAX_OUT_REQUEST_QUEUE = 1000;
  private static final int CHECKING_MEM_USAGE_BLOCKS = 512;
  private static final int HIGH_RAM_DISK_QUEUE_BYTES = 16 * 1024 * 1024;
  private static final int STANDARD_DISK_QUEUE_BYTES = 8 * 1024 * 1024;
  private static final long HIGH_RAM_HEAP_THRESHOLD = 256L * 1024 * 1024;
  private static final String DHT_ROUTERS =
      "dht.libtorrent.org:25401,router.bittorrent.com:6881,router.utorrent.com:6881";

  private SessionConfig() {}

  /**
   * Builds a mobile-tuned {@link SettingsPack}. When {@code local} is {@code true}, binds to
   * loopback and disables DHT for isolated tests.
   */
  static SettingsPack create(boolean local) {
    SettingsPack cfg = new SettingsPack();
    cfg.setString(
        settings_pack.string_types.user_agent.swigValue(),
        "Rill/1.0 libtorrent/" + libtorrent.version());
    cfg.setInteger(
        settings_pack.int_types.alert_mask.swigValue(),
        alert
            .error_notification
            .or_(alert.storage_notification)
            .or_(alert.status_notification)
            .or_(dht_bootstrap_alert.static_category)
            .to_int());
    cfg.connectionsLimit(CONNECTIONS_LIMIT)
        .maxPeerlistSize(MAX_PEERLIST_SIZE)
        .stopTrackerTimeout(STOP_TRACKER_TIMEOUT_SEC);
    cfg.setInteger(settings_pack.int_types.torrent_connect_boost.swigValue(), CONNECT_BOOST);
    cfg.setInteger(settings_pack.int_types.connection_speed.swigValue(), CONNECTION_SPEED);
    cfg.setInteger(settings_pack.int_types.utp_connect_timeout.swigValue(), UTP_CONNECT_TIMEOUT_MS);
    cfg.setInteger(settings_pack.int_types.dht_search_branching.swigValue(), DHT_SEARCH_BRANCHING);
    cfg.setInteger(
        settings_pack.int_types.max_concurrent_http_announces.swigValue(), MAX_HTTP_ANNOUNCES);
    cfg.setInteger(
        settings_pack.int_types.recv_socket_buffer_size.swigValue(), RECV_SOCKET_BUFFER_BYTES);
    cfg.setInteger(
        settings_pack.int_types.send_socket_buffer_size.swigValue(), SEND_SOCKET_BUFFER_BYTES);
    cfg.setInteger(
        settings_pack.int_types.send_buffer_watermark.swigValue(), SEND_BUFFER_WATERMARK);
    cfg.setInteger(
        settings_pack.int_types.send_buffer_low_watermark.swigValue(), SEND_BUFFER_LOW_WATERMARK);
    cfg.setInteger(
        settings_pack.int_types.send_buffer_watermark_factor.swigValue(),
        SEND_BUFFER_WATERMARK_FACTOR);
    cfg.setInteger(
        settings_pack.int_types.max_out_request_queue.swigValue(), MAX_OUT_REQUEST_QUEUE);
    int diskQueueBytes =
        Runtime.getRuntime().maxMemory() >= HIGH_RAM_HEAP_THRESHOLD
            ? HIGH_RAM_DISK_QUEUE_BYTES
            : STANDARD_DISK_QUEUE_BYTES;
    cfg.setInteger(settings_pack.int_types.max_queued_disk_bytes.swigValue(), diskQueueBytes);
    int cpus = Math.max(1, Runtime.getRuntime().availableProcessors());
    cfg.setInteger(settings_pack.int_types.aio_threads.swigValue(), Math.max(2, Math.min(4, cpus)));
    cfg.setInteger(
        settings_pack.int_types.hashing_threads.swigValue(), Math.max(1, Math.min(2, cpus / 2)));
    cfg.setInteger(
        settings_pack.int_types.checking_mem_usage.swigValue(), CHECKING_MEM_USAGE_BLOCKS);
    cfg.setInteger(
        settings_pack.int_types.mixed_mode_algorithm.swigValue(),
        settings_pack.bandwidth_mixed_algo_t.prefer_tcp.swigValue());
    cfg.setBoolean(settings_pack.bool_types.rate_limit_ip_overhead.swigValue(), false);
    cfg.setInteger(
        settings_pack.int_types.in_enc_policy.swigValue(),
        settings_pack.enc_policy.pe_enabled.swigValue());
    cfg.setInteger(
        settings_pack.int_types.out_enc_policy.swigValue(),
        settings_pack.enc_policy.pe_enabled.swigValue());
    cfg.setInteger(
        settings_pack.int_types.allowed_enc_level.swigValue(),
        settings_pack.enc_level.pe_both.swigValue());
    cfg.setBoolean(settings_pack.bool_types.prefer_rc4.swigValue(), true);
    cfg.setMaxMetadataSize(Transfer.MAX_BYTES);
    cfg.setBoolean(settings_pack.bool_types.ssrf_mitigation.swigValue(), true);
    cfg.setBoolean(settings_pack.bool_types.enable_natpmp.swigValue(), false);
    cfg.setBoolean(settings_pack.bool_types.enable_upnp.swigValue(), false);
    cfg.setBoolean(settings_pack.bool_types.enable_ip_notifier.swigValue(), false);
    cfg.setEnableLsd(false);
    cfg.setEnableDht(!local);
    cfg.setDhtBootstrapNodes(local ? "" : DHT_ROUTERS);
    cfg.listenInterfaces(local ? "127.0.0.1:0" : "0.0.0.0:0,[::]:0");
    return cfg;
  }
}
