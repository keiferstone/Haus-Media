require "supply"

module PlayRelease
  PACKAGE = "com.keiferstone.hausmedia"
  API = Google::Apis::AndroidpublisherV3
  module_function

  def code!(value)
    raise "Invalid Play version code" unless /\A[1-9][0-9]{0,9}\z/.match?(value) && value.to_i <= 2_100_000_000
    value.to_i
  end

  def run(track)
    code = code!(ENV.fetch("PLAY_VERSION_CODE"))
    raise "Unexpected Play track" unless %w[internal production].include?(track) && ENV.fetch("PLAY_TRACK") == track
    raise "Expected a manual main deployment" unless ENV["GITHUB_EVENT_NAME"] == "workflow_dispatch" &&
      ENV["GITHUB_REF"] == "refs/heads/main" && ENV["GITHUB_REPOSITORY_ID"] == "1518496280"

    Supply.config = FastlaneCore::Configuration.create(Supply::Options.available_options,
      package_name: PACKAGE, json_key: ENV.fetch("GOOGLE_APPLICATION_CREDENTIALS"),
      rescue_changes_not_sent_for_review: false)
    publish(Supply::Client.make_from_config, track, code)
  end

  # Keep all checks and writes in one Play edit. Never fall back to the newest version.
  def publish(client, track, code)
    client.begin_edit(package_name: PACKAGE)
    begin
      tracks = client.tracks("internal", "production").to_h { |t| [t.track, Array(t.releases)] }
      existing = tracks.fetch(track, [])
      raise "Target has a pending, halted or staged release" if existing.any? { |r| r.status != "completed" }
      codes = existing.flat_map(&:version_codes).map(&:to_i)
      raise "Version must be newer than the target" if codes.any? { |n| n >= code }

      case track
      when "internal"
        raise "Code 7 is reserved for the first manual upload" if code <= 7
        uploaded = client.upload_bundle(ENV.fetch("PLAY_AAB"))
        raise "Bundle version did not match request" unless uploaded.to_s == code.to_s
        release = API::TrackRelease.new(version_codes: [code.to_s], status: "completed")
      when "production"
        internal = tracks.fetch("internal", [])
        release = internal.first
        unless internal.one? && release.status == "completed" && Array(release.version_codes).map(&:to_s) == [code.to_s]
          raise "Requested version must be the sole completed internal build"
        end
      else
        raise "Unsupported track"
      end

      client.update_track(track, API::Track.new(track: track, releases: [release]))
      client.validate_current_edit!
      client.commit_current_edit!
    rescue StandardError
      client.abort_current_edit if client.current_edit
      raise
    end
    FastlaneCore::UI.success("Submitted #{PACKAGE} version #{code} to #{track}")
  end
end
