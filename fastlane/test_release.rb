require "fastlane"
require "yaml"
require_relative "play_release"

# Offline contract tests against the pinned Supply API. No network or signing key.
class FakePlay
  attr_reader :events, :current_edit
  def initialize(internal: ["7"], status: "completed", production: [], bundles: ["7"], apks: [], uploaded: 8, fail_validation: false, fail_versions: false)
    @tracks = [track("internal", internal, status), track("production", production, "completed")]
    @bundles, @apks = bundles, apks
    @uploaded, @fail_validation, @fail_versions = uploaded, fail_validation, fail_versions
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

  def tracks(*names) = names.empty? ? @tracks : @tracks.select { |t| names.include?(t.track) }
  def aab_version_codes
    raise "Version lookup failed" if @fail_versions
    @bundles
  end
  def apks_version_codes = @apks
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
  def abort_current_edit
    @events << :abort
    @current_edit = nil
  end
end

ENV["PLAY_AAB"] = "offline.aab"
(FakePlay.instance_methods(false) - [:track, :events]).each { |m| Supply::Client.instance_method(m) }
def check(expected, code: 8, tag_max: "0", **params)
  client = FakePlay.new(**params)
  begin
    PlayRelease.publish(client, code, tag_max)
  rescue RuntimeError
    raise unless expected.last == :abort
  end
  raise "Unexpected operations #{client.events.inspect}" unless expected == client.events
end
check([:upload, ["internal", ["8"]], :validate, :commit])
check([:upload, :abort], uploaded: 9)
check([:upload, ["internal", ["8"]], :validate, :abort], fail_validation: true)
check([:abort], status: "draft")
check([:abort], bundles: ["8"])
check([:abort], tag_max: "8")
check([:abort], fail_versions: true)
[
  [FakePlay.new(bundles: ["10"]), "0", 11],
  [FakePlay.new(apks: ["12"]), "0", 13],
  [FakePlay.new(production: ["11"]), "0", 12],
  [FakePlay.new(internal: ["10"], production: ["11"], bundles: ["8"], apks: ["12"]), "14", 15]
].each do |candidate, tag_max, expected|
  raise "Wrong next version" unless PlayRelease.resolve_version(candidate, tag_max) == expected
  raise "Read-only edit not closed" unless candidate.events == [:abort]
end
[
  [FakePlay.new(internal: [], bundles: [], apks: []), "0"],
  [FakePlay.new(bundles: ["2100000000"]), "0"],
  [FakePlay.new(fail_versions: true), "0"],
  [FakePlay.new, "2100000000"]
].each do |candidate, tag_max|
  begin
    PlayRelease.resolve_version(candidate, tag_max)
    raise "Invalid version state accepted"
  rescue RuntimeError => e
    raise if e.message == "Invalid version state accepted"
  end
  raise "Read-only edit not closed on failure" unless candidate.events == [:abort]
end
ENV["PLAY_TRACK"] = "internal"
ENV["GITHUB_EVENT_NAME"] = "workflow_dispatch"
ENV["GITHUB_REF"] = "refs/heads/main"
ENV["GITHUB_REPOSITORY_ID"] = "1518496280"
PlayRelease.authorize!
begin
  PlayRelease.run("production")
  raise "Production lane accepted"
rescue RuntimeError => e
  raise unless e.message == "Unexpected Play track"
end
workflow = YAML.safe_load_file(File.join(__dir__, "..", ".github", "workflows", "android.yml"), aliases: true)
inputs = workflow.fetch(true).fetch("workflow_dispatch").fetch("inputs")
raise "Unexpected workflow actions" unless inputs.fetch("action").fetch("options") == %w[verify upload]
raise "Play track must only be set for publishing" if workflow.fetch("env").key?("PLAY_TRACK")
publish = workflow.fetch("jobs").fetch("publish")
record = workflow.fetch("jobs").fetch("record-internal-release")
raise "Upload must use the internal track" unless publish.fetch("env").fetch("PLAY_TRACK") == "internal"
unless [publish, record].all? { |job| job.fetch("if").include?("inputs.action == 'upload'") }
  raise "Upload and release recording conditions differ"
end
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
