require "fastlane"
require_relative "play_release"

# Offline contract tests against the pinned Supply API. No network or signing key.
class FakePlay
  attr_reader :events, :current_edit
  def initialize(internal: ["8"], status: "completed", production: ["7"], target: "completed", uploaded: 8, fail_validation: false)
    @tracks = [track("internal", internal, status), track("production", production, target)]
    @uploaded, @fail_validation = uploaded, fail_validation
    @events = []
  end

  def track(name, versions, status)
    releases = versions.empty? ? [] : [AndroidPublisher::TrackRelease.new(version_codes: versions, status: status)]
    AndroidPublisher::Track.new(track: name, releases: releases)
  end

  def begin_edit(package_name:)
    raise unless package_name == "com.keiferstone.hausmedia"
    @current_edit = true
  end

  def tracks(*names) = @tracks.select { |t| names.include?(t.track) }
  def upload_bundle(path)
    @events << :upload
    @uploaded
  end
  def update_track(track, value)
    raise unless value.track == track && value.releases.one? && value.releases.first.status == "completed"
    @events << [track, value.releases.first.version_codes]
  end
  def validate_current_edit!
    @events << :validate
    raise "Validation failed" if @fail_validation
  end
  def commit_current_edit! = @events << :commit
  def abort_current_edit = @events << :abort
end

ENV["PLAY_AAB"] = "offline.aab"
(FakePlay.instance_methods(false) - [:track, :events]).each { |m| Supply::Client.instance_method(m) }
def check(track, expected, **params)
  client = FakePlay.new(**params)
  begin
    PlayRelease.publish(client, track, 8)
  rescue RuntimeError
    raise unless expected.last == :abort
  end
  raise "Unexpected operations #{client.events.inspect}" unless expected == client.events
end
check("internal", [:upload, ["internal", ["8"]], :validate, :commit], internal: ["7"])
check("internal", [:upload, :abort], internal: [], uploaded: 9)
check("production", [["production", ["8"]], :validate, :commit])
check("production", [["production", ["8"]], :validate, :abort], fail_validation: true)
check("production", [:abort], internal: ["9"])
check("production", [:abort], internal: [])
check("production", [:abort], internal: ["8", "9"])
check("production", [:abort], status: "draft")
check("production", [:abort], target: "inProgress")
check("production", [:abort], production: ["8"])
raise unless PlayRelease.code!("8") == 8
["0", "-1", "08", "2100000001", "8\n", "8;exit"].each do |v|
  begin
    PlayRelease.code!(v)
  rescue RuntimeError
    next
  end
  raise "Accepted invalid code"
end
puts "Play deployment checks passed"
