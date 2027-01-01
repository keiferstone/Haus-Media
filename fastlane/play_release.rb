require "supply"

module PlayRelease
  PACKAGE = "com.keiferstone.hausmedia"
  API = Google::Apis::AndroidpublisherV3
  module_function

  def code!(value)
    raise "Invalid Play version code" unless /\A[1-9][0-9]{0,9}\z/.match?(value) && value.to_i <= 2_100_000_000
    value.to_i
  end

  def authorize!
    raise "Unexpected Play track" unless ENV["PLAY_TRACK"] == "internal"
    raise "Expected a manual main deployment" unless ENV["GITHUB_EVENT_NAME"] == "workflow_dispatch" &&
      ENV["GITHUB_REF"] == "refs/heads/main" && ENV["GITHUB_REPOSITORY_ID"] == "1518496280"
  end

  def client
    Supply.config = FastlaneCore::Configuration.create(Supply::Options.available_options,
      package_name: PACKAGE, json_key: ENV.fetch("GOOGLE_APPLICATION_CREDENTIALS"),
      rescue_changes_not_sent_for_review: false)
    Supply::Client.make_from_config
  end

  def next_code(client, tag_max, tracks = client.tracks)
    codes = client.aab_version_codes + client.apks_version_codes +
      tracks.flat_map { |track| Array(track.releases).flat_map { |release| Array(release.version_codes) } }
    raise "No uploaded versions found; complete the first Play upload" if codes.empty?
    codes = codes.map { |value| code!(value.to_s) }
    raise "Expected an existing upload with version code at least 7" if codes.max < 7
    tag_max = Integer(tag_max, 10)
    raise "Invalid GitHub tag version" if tag_max.negative? || tag_max > 2_100_000_000
    code!(([codes.max, tag_max].max + 1).to_s)
  end

  def resolve_version(client, tag_max)
    client.begin_edit(package_name: PACKAGE)
    begin
      next_code(client, tag_max)
    ensure
      client.abort_current_edit if client.current_edit
    end
  end

  def run(track)
    authorize!
    raise "Unexpected Play track" unless track == "internal"
    code = code!(ENV.fetch("PLAY_VERSION_CODE"))
    publish(client, code, ENV.fetch("PLAY_TAG_MAX"))
  end

  def publish(client, code, tag_max)
    client.begin_edit(package_name: PACKAGE)
    begin
      tracks = client.tracks
      existing = tracks.select { |track| track.track == "internal" }.flat_map { |track| Array(track.releases) }
      raise "Target has a pending, halted or staged release" if existing.any? { |r| r.status != "completed" }
      raise "Version state changed; start a new workflow run" unless next_code(client, tag_max, tracks) == code
      uploaded = client.upload_bundle(ENV.fetch("PLAY_AAB"))
      raise "Bundle version did not match request" unless uploaded.to_s == code.to_s
      release = API::TrackRelease.new(version_codes: [code.to_s], status: "completed")
      client.update_track("internal", API::Track.new(track: "internal", releases: [release]))
      client.validate_current_edit!
      client.commit_current_edit!
    rescue StandardError
      client.abort_current_edit if client.current_edit
      raise
    end
    FastlaneCore::UI.success("Submitted #{PACKAGE} version #{code} to internal")
  end
end
