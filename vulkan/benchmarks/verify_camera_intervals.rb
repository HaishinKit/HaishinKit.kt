require 'json'
require 'zlib'
require_relative 'camera_interval_stats'

abort 'Usage: ruby verify_camera_intervals.rb recording.json.gz [...]' if ARGV.empty?

ARGV.each do |path|
  document = JSON.parse(Zlib::GzipReader.open(path, &:read))
  raise 'Incomplete recording' unless document['complete']
  rows = document.fetch('results')
  %w[OpenGL Vulkan].each do |backend|
    repeats = rows.select { |trial| trial['backend'] == backend }.map { |trial| trial['repeat'] }.sort
    raise 'Incomplete trial set' unless repeats == (1..document.fetch('repetitions')).to_a
  end
  trace = rows.flat_map do |trial|
    trial.fetch('input').map { |row| [trial.fetch('backend')] + row }
  end.uniq
  rows.each do |trial|
    expected = trial.fetch('statistics')
    copy = Marshal.load(Marshal.dump(trial))
    CameraIntervalStats.analyze_trial(copy, trace)
    raise "Statistics differ: #{trial['backend']} trial #{trial['repeat']}" unless copy['statistics'] == expected
  end
  summary = JSON.parse(File.read(path.sub(/\.json\.gz\z/, '.summary.json')))
  stripped = Marshal.load(Marshal.dump(document))
  stripped['results'].each { |trial| %w[camera output input].each { |key| trial.delete(key) } }
  stripped['rawFile'] = File.basename(path)
  raise 'Summary differs from numeric samples' unless stripped == summary
  puts "Archive and summary verified: #{path}"
end
