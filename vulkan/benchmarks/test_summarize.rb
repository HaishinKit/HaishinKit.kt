require 'json'
require 'open3'
require 'rbconfig'
require 'tempfile'

document = JSON.parse(File.read(File.join(__dir__, '2026-11-28-pixel8.json')))

def summarize(document)
  Tempfile.create(['renderer-recording', '.json']) do |file|
    file.write(JSON.generate(document))
    file.flush
    Open3.capture3(RbConfig.ruby, File.join(__dir__, 'summarize.rb'), file.path)
  end
end

_, error, status = summarize(document)
raise "Complete archive rejected: #{error}" unless status.success?

partial = Marshal.load(Marshal.dump(document))
partial['repetitions'] = 1
partial['results'] = partial['results'].first(2)
_, error, status = summarize(partial)
raise 'Interrupted one-repeat run accepted' unless !status.success? && error.include?('Incomplete scenario set')

missing_trial = Marshal.load(Marshal.dump(document))
missing_trial['results'].pop
_, error, status = summarize(missing_trial)
raise 'Missing backend trial accepted' unless !status.success? && error.include?('Incomplete trial set')

unsupported = Marshal.load(Marshal.dump(document))
unsupported['results'].each { |row| row['skipped'] = 'Unsupported configuration' }
_, error, status = summarize(unsupported)
raise 'All-skipped run accepted' unless !status.success? && error.include?('No supported trials ran')

puts 'Synthetic summary checks passed'
